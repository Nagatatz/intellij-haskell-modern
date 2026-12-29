package io.github.nagatatz.haskellmodern.lsp

import com.intellij.codeInsight.hints.InlayHintsSettings
import com.intellij.codeInsight.hints.presentation.PresentationFactory
import com.intellij.codeInsight.hints.presentation.PresentationRenderer
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import io.github.nagatatz.haskellmodern.lang.HaskellFileType
import io.github.nagatatz.haskellmodern.lang.HaskellLanguage
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener

internal class HaskellHintEditors : EditorFactoryListener {
    override fun editorCreated(event: EditorFactoryEvent) {
        val editor = event.editor
        if (editor.editorKind == EditorKind.MAIN_EDITOR && editor.virtualFile?.fileType == HaskellFileType) {
            editor.project?.service<HlsTypeHints>()?.open(editor)
        }
    }

    override fun editorReleased(event: EditorFactoryEvent) {
        event.editor.project?.serviceIfCreated<HlsTypeHints>()?.close(event.editor)
    }
}

@Service(Service.Level.PROJECT)
internal class HlsTypeHints(private val project: Project, private val scope: CoroutineScope) : Disposable {
    private val editors = mutableMapOf<Editor, Session>()

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            InlayHintsSettings.INLAY_SETTINGS_CHANGED,
            object : InlayHintsSettings.SettingsListener {
                override fun globalEnabledStatusChanged(newEnabled: Boolean) = refresh()
                override fun languageStatusChanged() = refresh()
            },
        )
    }

    fun open(editor: Editor) {
        val session = Session(editor)
        editors[editor] = session
        Disposer.register(this, session)
        editor.document.addDocumentListener(session, session)
        editor.contentComponent.addHierarchyListener(session)
        session.update()
    }

    fun close(editor: Editor) {
        val session = editors.remove(editor) ?: return
        Disposer.dispose(session)
    }

    override fun dispose() = editors.clear()

    fun refresh() {
        scope.launch(Dispatchers.EDT) { updateAll() }
    }

    // An imported binding may have changed. Cancel old requests even in unedited consumers.
    private fun updateAll() {
        editors.values.forEach { it.update() }
    }

    private fun enabled() = HaskellSettings.state.inlayHintsEnabled &&
        InlayHintsSettings.instance().hintsShouldBeShown(HaskellLanguage)

    private inner class Session(val editor: Editor) : DocumentListener, HierarchyListener, Disposable {
        private val shown = mutableListOf<Inlay<*>>()
        private var pending: Job? = null

        override fun documentChanged(event: DocumentEvent) = updateAll()

        override fun hierarchyChanged(event: HierarchyEvent) {
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) update()
        }

        override fun dispose() {
            editor.contentComponent.removeHierarchyListener(this)
            clear()
        }

        private fun clear() {
            pending?.cancel()
            shown.forEach { it.dispose() }
            shown.clear()
        }

        fun update() {
            clear()
            // Hidden tabs fetch fresh types when they become visible again.
            if (!editor.contentComponent.isShowing || !enabled()) return
            pending = scope.launch(Dispatchers.EDT) {
                delay(500)
                val file = editor.virtualFile ?: return@launch
                val client = HlsIntegrationProvider.runningClient(project) ?: return@launch
                val document = editor.document
                val stamp = document.modificationStamp
                val source = document.immutableCharSequence
                val bindings = withContext(Dispatchers.Default) { localBindings(source) }
                for (binding in bindings) {
                    if (editor.isDisposed || document.modificationStamp != stamp) return@launch
                    val line = document.getLineNumber(binding.offset)
                    val column = binding.offset - document.getLineStartOffset(line)
                    val hint = withContext(Dispatchers.Default) {
                        HaskellDocumentationBuilder.requestHover(client, file, line, column)?.let(binding::hint)
                    } ?: continue
                    if (editor.isDisposed || document.modificationStamp != stamp || !enabled() ||
                        client !== HlsIntegrationProvider.runningClient(project)) return@launch
                    val factory = PresentationFactory(editor)
                    val renderer = PresentationRenderer(factory.roundWithBackgroundAndSmallInset(factory.smallText(hint)))
                    editor.inlayModel.addInlineElement(binding.end, true, renderer)?.let(shown::add)
                }
            }
        }
    }
}
