package io.github.nagatatz.haskellmodern.lsp

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.platform.eel.path.EelPath
import com.intellij.platform.eel.provider.EelProviderUtil
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.asEelPath
import com.intellij.platform.eel.provider.asNioPath
import com.intellij.platform.lsp.api.LspServerListener
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import com.intellij.platform.lsp.api.customization.LspCodeLensCustomizer
import com.intellij.platform.lsp.api.customization.LspCodeLensDisabled
import com.intellij.platform.lsp.api.customization.LspCodeLensSupport
import com.intellij.platform.lsp.api.customization.LspInlayHintCustomizer
import com.intellij.platform.lsp.api.customization.LspInlayHintDisabled
import com.intellij.platform.lsp.api.customization.LspInlayHintSupport
import com.intellij.platform.lsp.api.customization.LspCustomization
import com.intellij.platform.lsp.api.customization.LspHoverCustomizer
import com.intellij.platform.lsp.api.customization.LspHoverDisabled
import com.intellij.platform.lsp.api.customization.LspRenameCustomizer
import com.intellij.platform.lsp.api.customization.LspRenameSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensCustomizer
import com.intellij.platform.lsp.api.customization.LspSemanticTokensDisabled
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.psi.PsiFile
import com.intellij.util.execution.ParametersListUtil
import io.github.nagatatz.haskellmodern.cabal.CabalFileType
import io.github.nagatatz.haskellmodern.lang.HaskellFile
import io.github.nagatatz.haskellmodern.lang.HaskellFileType
import io.github.nagatatz.haskellmodern.settings.ClientOptions
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import io.github.nagatatz.haskellmodern.settings.HaskellSettingsConfigurable
import org.eclipse.lsp4j.ConfigurationItem
import org.eclipse.lsp4j.InitializeResult

class HlsClientDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Haskell Language Server") {

    private val eelDescriptor = EelProviderUtil.getEelDescriptor(project)
    private val isRemote get() = eelDescriptor != LocalEelDescriptor

    override fun isSupportedFile(file: VirtualFile): Boolean = isHlsFile(file)

    override fun getLanguageId(file: VirtualFile): String =
        if (file.fileType == CabalFileType) "cabal" else "haskell"

    override fun createCommandLine(): GeneralCommandLine {
        val settings = HaskellSettings.state
        val located = HlsLocator.locateHls(project, settings.hlsPath)
        if (located == null) {
            notifyNotFound(project)
            throw ExecutionException(
                "haskell-language-server-wrapper not found on PATH or in ~/.ghcup/bin. " +
                    "Install it with ghcup or set the path in Settings | Languages & Frameworks | Haskell.",
            )
        }
        LOG.info("Starting HLS: ${located.targetPath} (remote=$isRemote)")
        val cmd = GeneralCommandLine(located.exe.toString())
            .withParameters("--lsp")
            .withParameters(ParametersListUtil.parse(settings.hlsExtraArgs))
            .withCharset(Charsets.UTF_8)
        project.basePath?.let { cmd.withWorkingDirectory(java.nio.file.Path.of(it)) }
        HlsLocator.launchPath(project, located)?.let { cmd.withEnvironment("PATH", it) }
        return cmd
    }

    // ---- Dev Container / WSL 対応: IDE 側 (routed) パス <-> ターゲット側パス ----

    override fun getFilePath(file: VirtualFile): String {
        if (!isRemote) return super.getFilePath(file)
        val nio = file.toNioPathOrNull() ?: return super.getFilePath(file)
        return try {
            nio.asEelPath().toString()
        } catch (e: Exception) {
            super.getFilePath(file)
        }
    }

    override fun findLocalFileByPath(path: String): VirtualFile? {
        if (!isRemote) return super.findLocalFileByPath(path)
        return try {
            val nio = EelPath.parse(path, eelDescriptor).asNioPath()
            VirtualFileManager.getInstance().findFileByNioPath(nio)
        } catch (e: Exception) {
            super.findLocalFileByPath(path)
        }
    }

    // ---- 設定 ----

    override fun createInitializationOptions(): Any = HlsConfig.fullSettings()

    override fun getWorkspaceConfiguration(item: ConfigurationItem): Any? = when (item.section) {
        "haskell" -> HlsConfig.haskellSection()
        null, "" -> HlsConfig.fullSettings()
        else -> null
    }

    override val lspServerListener = object : LspServerListener {
        override fun serverInitialized(params: InitializeResult) {
            project.serviceIfCreated<HlsTypeHints>()?.refresh()
        }

        override fun serverStopped(shutdownNormally: Boolean) {
            project.serviceIfCreated<HlsTypeHints>()?.refresh()
        }
    }

    override val lspCustomization: LspCustomization = HaskellCustomization(HaskellSettings.state.clientOptions())

    companion object {
        private val LOG = logger<HlsClientDescriptor>()

        fun isHlsFile(file: VirtualFile): Boolean =
            file.fileType == HaskellFileType || (file.fileType == CabalFileType && file.extension == "cabal")

        fun notifyNotFound(project: Project) {
            NotificationGroupManager.getInstance().getNotificationGroup("Haskell")
                .createNotification(
                    "Haskell Language Server not found",
                    "Install HLS via <code>ghcup install hls</code> (inside the Dev Container if you use one), " +
                        "or configure the executable path.",
                    NotificationType.WARNING,
                )
                .addAction(NotificationAction.createSimpleExpiring("Open settings") {
                    ShowSettingsUtil.getInstance().showSettingsDialog(project, HaskellSettingsConfigurable::class.java)
                })
                .notify(project)
        }
    }
}

internal class HaskellCustomization(options: ClientOptions) : LspCustomization() {
    // Quick Documentation supplies the Hoogle fallback, so avoid a duplicate hover.
    override val hoverCustomizer: LspHoverCustomizer = LspHoverDisabled

    // IDEA 2026.2 defaults both features to plain text and TextMate. Our files have their own PSI.
    override val renameCustomizer: LspRenameCustomizer = object : LspRenameSupport() {
        override fun shouldRunRename(psiFile: PsiFile): Boolean = psiFile is HaskellFile
    }
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer =
        if (options.semanticTokens) object : LspSemanticTokensSupport() {
            override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean = psiFile is HaskellFile
        } else LspSemanticTokensDisabled

    override val inlayHintCustomizer: LspInlayHintCustomizer =
        if (options.inlayHints) LspInlayHintSupport() else LspInlayHintDisabled
    override val codeLensCustomizer: LspCodeLensCustomizer =
        if (options.codeLens) LspCodeLensSupport() else LspCodeLensDisabled
}
