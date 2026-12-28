package io.github.nagatatz.haskellmodern.editor

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal object Toolchain {
    fun report(
        name: String,
        located: HlsLocator.Located?,
        configured: String = "",
        candidate: ((String) -> HlsLocator.Located?)? = null,
        execute: (HlsLocator.Located, String) -> ProcessOutput,
    ): String = buildString {
        appendLine(name)
        if (located == null) {
            if (configured.isNotBlank()) {
                appendLine("Cannot resolve configured path: " + configured.trim())
                appendLine("Check the path in the project environment, or clear it in Haskell settings for automatic detection.")
            } else {
                appendLine("Not found on PATH or in ghcup. Check the project environment and Haskell settings.")
            }
            return@buildString
        }
        appendLine(located.targetPath)
        val commands = if (name == "HLS" &&
            located.exe.fileName?.toString()?.lowercase()?.removeSuffix(".exe") == "haskell-language-server-wrapper"
        ) listOf("--version", "--probe-tools") else listOf("--version")
        for (argument in commands) {
            appendLine(argument)
            val output = try {
                execute(located, argument)
            } catch (e: ExecutionException) {
                appendLine("Could not start: " + e.message)
                break
            }
            if (output.isCancelled) break
            if (output.isTimeout) {
                appendLine("Timed out after 10 seconds.")
                break
            }
            if (output.exitCode != 0) appendLine("Exit code: " + output.exitCode)
            for (text in listOf(output.stdout, output.stderr)) {
                if (text.isNotBlank()) appendLine(text.trim().take(8000))
            }
            if (argument == "--probe-tools" && candidate != null) {
                appendLine(HlsCompatibility.check(output, candidate, execute))
            }
        }
    }
}

open class ToolchainAction : DumbAwareAction() {
    protected open fun trusted(project: Project) = TrustedProjects.isProjectTrusted(project)

    private fun eligible(e: AnActionEvent) = e.project?.takeIf { trusted(it) }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = eligible(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        eligible(e)?.let(::probe)
    }

    protected open fun probe(current: Project) {
        object : Task.Backgroundable(current, "Checking Haskell tools", true) {
            private val reports = mutableListOf<String>()

            override fun run(indicator: ProgressIndicator) {
                val tools = mapOf("GHC" to listOf("ghc"), "Cabal" to listOf("cabal"), "HLS" to HlsLocator.HLS_NAMES)
                for ((name, executables) in tools) {
                    indicator.checkCanceled()
                    indicator.text = "Checking $name"
                    val configured = if (name == "HLS") HaskellSettings.state.hlsPath else ""
                    val located = try {
                        HlsLocator.locate(current, configured, executables)
                    } catch (_: InvalidPathException) {
                        null
                    }
                    val path = located?.let { HlsLocator.launchPath(current, it) }
                    reports.add(Toolchain.report(name, located, configured, { candidate ->
                        HlsLocator.wrapperCandidate(current, path, candidate)
                    }) { tool, argument ->
                        indicator.checkCanceled()
                        val command = GeneralCommandLine(tool.exe.toString()).withParameters(argument)
                            .withCharset(Charsets.UTF_8)
                        if (path != null) command.withEnvironment("PATH", path)
                        current.basePath?.let { command.withWorkingDirectory(Path.of(it)) }
                        CapturingProcessHandler(command).runProcessWithProgressIndicator(indicator, 10_000, true)
                    })
                }
            }

            override fun onSuccess() {
                if (!current.isDisposed) ToolchainDialog(current, reports.joinToString("\n")).show()
            }
        }.queue()
    }
}

private class ToolchainDialog(project: Project, report: String) : DialogWrapper(project) {
    private val text = JBTextArea(report, 24, 80).apply {
        isEditable = false
        caretPosition = 0
    }

    init {
        title = "Haskell Toolchain"
        init()
    }

    override fun createCenterPanel() = JBScrollPane(text)
    override fun createActions() = arrayOf(okAction)
}
