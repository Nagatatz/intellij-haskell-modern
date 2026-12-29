package io.github.nagatatz.haskellmodern.run

import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.toNioPathOrNull
import io.github.nagatatz.haskellmodern.lsp.asEelPath
import io.github.nagatatz.haskellmodern.hoogle.HoogleQuery
import io.github.nagatatz.haskellmodern.lang.HaskellFileType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

@Service(Service.Level.PROJECT)
internal class CabalRepl(private val project: Project, scope: CoroutineScope) {
    private val session = AtomicReference<ProcessHandler?>()
    private val input = Channel<Pair<ProcessHandler, String>>(capacity = 16)

    init {
        scope.launch(Dispatchers.IO) {
            for ((handler, text) in input) {
                try {
                    if (handler !== active()) throw IOException()
                    val stream = handler.processInput ?: throw IOException()
                    stream.write(text.toByteArray(Charsets.UTF_8))
                    stream.flush()
                } catch (_: IOException) {
                    project.warn("The REPL session changed or closed. Start Cabal REPL and try again.")
                }
            }
        }
    }

    fun attach(handler: ProcessHandler) {
        session.set(handler)
        handler.addProcessListener(object : ProcessListener {
            override fun processTerminated(event: ProcessEvent) {
                session.compareAndSet(handler, null)
            }
        })
    }

    private fun active() = session.get()?.takeUnless { it.isProcessTerminating || it.isProcessTerminated }

    fun send(text: String): Boolean {
        val handler = active() ?: return false
        return input.trySend(handler to text).isSuccess
    }
}

private fun Project.warn(message: String) {
    NotificationGroupManager.getInstance().getNotificationGroup("Haskell")
        .createNotification(message, NotificationType.WARNING).notify(this)
}

internal class StartReplAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val type = ConfigurationTypeUtil.findConfigurationType(CabalRunType::class.java)
        val config = CabalRunConfiguration(project, type.configurationFactories.single())
        config.name = "Cabal REPL"
        config.command = CabalCommand.REPL
        val base = project.basePath?.let { Path.of(it) }
        val parent = e.getData(CommonDataKeys.VIRTUAL_FILE)?.parent?.toNioPathOrNull()
        if (base != null && parent != null && parent.startsWith(base)) config.directory = base.relativize(parent).toString()
        ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), config).buildAndExecute()
    }
}

internal abstract class SendReplAction(private val kind: ReplInput) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = e.project != null && editor != null &&
            e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType == HaskellFileType &&
            (kind != ReplInput.SELECTION || editor.selectionModel.hasSelection())
    }

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val project = e.project ?: return
        val text = if (kind == ReplInput.LOAD) {
            val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
            FileDocumentManager.getInstance().saveDocument(editor.document)
            file.toNioPathOrNull()?.asEelPath()?.toString()
        } else {
            editor.selectionModel.selectedText ?: HoogleQuery.atOffset(editor.document.charsSequence, editor.caretModel.offset)
        }
        val command = text?.let(kind::command)
        if (command == null) {
            project.warn("Select a valid Haskell expression or identifier for this command.")
        } else if (!project.service<CabalRepl>().send(command)) {
            project.warn("No available REPL. Start Cabal REPL and wait for the GHCi prompt.")
        }
    }
}

internal class SendSelectionAction : SendReplAction(ReplInput.SELECTION)
internal class LoadFileAction : SendReplAction(ReplInput.LOAD)
internal class TypeAction : SendReplAction(ReplInput.TYPE)
internal class InfoAction : SendReplAction(ReplInput.INFO)
