package io.github.nagatatz.haskellmodern.hoogle

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import io.github.nagatatz.haskellmodern.settings.HoogleMode
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/** Hoogle writes to a shared database, so serialize explicit updates across open projects. */
internal object LocalHoogleIndex {
    private val updating = AtomicBoolean(false)

    fun command(executable: String, directory: Path): GeneralCommandLine =
        GeneralCommandLine(executable, "generate", "--local").withWorkingDirectory(directory).withCharset(Charsets.UTF_8)

    fun status(output: ProcessOutput): String = when {
        output.isCancelled -> "Update cancelled"
        output.isTimeout -> "Hoogle timed out"
        output.exitCode != 0 -> "Hoogle failed (exit code " + output.exitCode + ")"
        else -> "Local index updated"
    }

    fun update(current: Project, finished: (String) -> Unit) {
        if (!TrustedProjects.isProjectTrusted(current)) return finished("Trust this project first")
        val settings = HaskellSettings.state
        if (settings.hoogleMode != HoogleMode.CLI) return finished("Select the CLI backend in Haskell settings")
        val directory = current.basePath?.let { Path.of(it) } ?: return finished("No project directory")
        val cli = settings.hoogleCliPath.ifBlank { "hoogle" }
        if (!updating.compareAndSet(false, true)) return finished("An update is already running")
        object : Task.Backgroundable(current, "Updating local Hoogle index", true) {
            private var message = "Update cancelled"

            override fun run(indicator: ProgressIndicator) {
                try {
                    val path = cli.takeIf { it.contains('/') || it.contains('\\') }.orEmpty()
                    val tool = HlsLocator.locate(current, path, listOf(cli))
                    if (tool == null) {
                        message = "Hoogle not found. Check the CLI path."
                        return
                    }
                    indicator.checkCanceled()
                    val process = CapturingProcessHandler(command(tool.exe.toString(), directory))
                    message = status(process.runProcessWithProgressIndicator(indicator, 600_000, true))
                } catch (_: ExecutionException) {
                    message = "Cannot start Hoogle. Check the CLI path."
                } catch (_: InvalidPathException) {
                    message = "Invalid Hoogle CLI path"
                }
            }

            override fun onFinished() {
                updating.set(false)
                if (!current.isDisposed) finished(message)
            }
        }.queue()
    }
}
