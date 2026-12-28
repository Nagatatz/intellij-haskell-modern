package io.github.nagatatz.haskellmodern.hackage

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.eel.provider.EelProviderUtil
import com.intellij.platform.eel.provider.LocalEelDescriptor
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal class SourceDownload private constructor(val directory: Path, val packageId: String) {
    companion object {
        private fun localDirectory(path: Path): Boolean =
            path.root?.toString()?.startsWith("\\\\") != true && EelProviderUtil.getEelDescriptor(path) == LocalEelDescriptor

        fun prepare(parent: Path, pkg: PackageVersion, isLocal: (Path) -> Boolean = ::localDirectory): SourceDownload {
            val id = "${pkg.name}-${pkg.number}"
            require(Regex("""[a-zA-Z0-9]+(?:-[a-zA-Z0-9]+)*-[0-9]+(?:\.[0-9]+)*""").matches(id))
            // A local project may still select a WSL folder or a link to a remote directory.
            require(isLocal(parent)) { "Choose a local directory for Hackage sources" }
            val destination = parent.toRealPath()
            require(isLocal(destination)) { "Choose a local directory for Hackage sources" }
            return SourceDownload(Files.createTempDirectory(destination, "hackage-"), id)
        }
    }

    fun command(executable: Path) = GeneralCommandLine(executable.toString(), "get", packageId, "--destdir=$directory")
        .withWorkingDirectory(directory).withCharset(Charsets.UTF_8)

    fun sources(checkCancelled: () -> Unit): List<String> {
        val root = directory.resolve(packageId)
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return emptyList()
        return Files.walk(root).use { paths ->
            paths.peek { checkCancelled() }
                .filter { it.fileName.toString().substringAfterLast('.') in setOf("hs", "lhs", "hsc", "hsig", "hs-boot") }
                .filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }
                .map { root.relativize(it).toString() }
                .sorted().toList()
        }
    }

    fun resolve(name: String): Path? {
        val root = directory.resolve(packageId)
        val path = root.resolve(name).normalize()
        if (!path.startsWith(root) || !Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        return path.takeIf { it.toRealPath() == it }
    }
}

class DownloadSourcesAction : DumbAwareAction() {
    private fun eligible(project: Project) = TrustedProjects.isProjectTrusted(project) && HlsLocator.isLocal(project)

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let(::eligible) == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val current = e.project?.takeIf(::eligible) ?: return
        val pkg = choosePackage(current, "Download Hackage Sources") ?: return
        val chooser = FileChooserDescriptorFactory.singleDir()
            .withTitle("Download ${pkg.name}-${pkg.number} with cabal get into a new folder under…")
        val parent = FileChooser.chooseFile(chooser, current, null) ?: return
        if (current.isDisposed || !eligible(current)) return
        object : Task.Backgroundable(current, "Downloading ${pkg.name} sources", true) {
            private lateinit var download: SourceDownload
            private var files: List<String> = emptyList()

            override fun run(indicator: ProgressIndicator) {
                val cabal = HlsLocator.locate(current, "", listOf("cabal")) ?: throw IOException("Cannot find cabal")
                indicator.checkCanceled()
                download = SourceDownload.prepare(parent.toNioPath(), pkg)
                val handler = CapturingProcessHandler(download.command(cabal.exe))
                val output = handler.runProcessWithProgressIndicator(indicator, 300_000, true)
                indicator.checkCanceled()
                if (output.isTimeout) throw IOException("cabal get timed out")
                if (output.isCancelled || output.exitCode != 0) throw IOException("cabal get failed (exit ${output.exitCode})")
                files = download.sources(indicator::checkCanceled)
                if (files.isEmpty()) throw IOException("No Haskell sources in ${download.directory}")
            }

            override fun onSuccess() {
                if (current.isDisposed) return
                JBPopupFactory.getInstance().createPopupChooserBuilder(files)
                    .setTitle("Open source from ${download.packageId}")
                    .setNamerForFiltering { it }
                    .setItemChosenCallback { file -> open(current, download, file) }
                    .createPopup().showCenteredInCurrentWindow(current)
            }

            override fun onThrowable(error: Throwable) {
                if (!current.isDisposed) Messages.showErrorDialog(current, error.message ?: "Download failed", "Hackage")
            }
        }.queue()
    }

    private fun open(current: Project, download: SourceDownload, name: String) {
        if (current.isDisposed) return
        object : Task.Backgroundable(current, "Opening $name", true) {
            private var source: com.intellij.openapi.vfs.VirtualFile? = null

            override fun run(indicator: ProgressIndicator) {
                source = download.resolve(name)?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) }
            }

            override fun onSuccess() {
                if (current.isDisposed) return
                val file = source?.takeIf { it.isValid }
                if (file == null) Messages.showErrorDialog(current, "Source no longer available", "Hackage")
                else OpenFileDescriptor(current, file).navigate(true)
            }
        }.queue()
    }
}
