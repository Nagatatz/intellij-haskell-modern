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

// HLS answers hover from its last finished analysis while a newer one is still running.
// Keep asking for about a minute after an edit so that a stale type is replaced.
private val HOVER_DELAYS_MS = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)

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
        private val shown = mutableMapOf<LocalBinding, Pair<String, Inlay<*>>>()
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
            shown.values.forEach { (_, inlay) -> inlay.dispose() }
            shown.clear()
        }

        fun update() {
            clear()
            // Hidden tabs fetch fresh types when they become visible again.
            if (!editor.contentComponent.isShowing || !enabled()) return
            pending = scope.launch(Dispatchers.EDT) {
                delay(HOVER_DELAYS_MS.first())
                val file = editor.virtualFile ?: return@launch
                val client = HlsIntegrationProvider.runningClient(project) ?: return@launch
                val document = editor.document
                val stamp = document.modificationStamp
                val source = document.immutableCharSequence
                val bindings = withContext(Dispatchers.Default) { localBindings(source) }
                if (bindings.isEmpty()) return@launch
                for (round in HOVER_DELAYS_MS.indices) {
                    if (round > 0) delay(HOVER_DELAYS_MS[round])
                    for (binding in bindings) {
                        if (editor.isDisposed || document.modificationStamp != stamp) return@launch
                        val line = document.getLineNumber(binding.offset)
                        val column = binding.offset - document.getLineStartOffset(line)
                        val hint = withContext(Dispatchers.Default) {
                            HaskellDocumentationBuilder.requestHover(client, file, line, column)?.let(binding::hint)
                        }
                        if (editor.isDisposed || document.modificationStamp != stamp || !enabled() ||
                            client !== HlsIntegrationProvider.runningClient(project)) return@launch
                        show(binding, hint)
                    }
                }
            }
        }

        private fun show(binding: LocalBinding, hint: String?) {
            if (shown[binding]?.first == hint) return
            shown.remove(binding)?.second?.dispose()
            if (hint == null) return
            val factory = PresentationFactory(editor)
            val renderer = PresentationRenderer(factory.roundWithBackgroundAndSmallInset(factory.smallText(hint)))
            editor.inlayModel.addInlineElement(binding.end, true, renderer)?.let { shown[binding] = hint to it }
        }
    }
}
