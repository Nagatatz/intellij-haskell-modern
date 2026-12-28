package io.github.nagatatz.haskellmodern.hackage

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import io.github.nagatatz.haskellmodern.cabal.CabalFileType
import java.nio.file.Files

class LoadHackageIndexAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val current = e.project ?: return
        val descriptor = FileChooserDescriptorFactory.singleFile().withTitle("Select Cabal 01-index.tar or 00-index.tar")
        val file = FileChooser.chooseFile(descriptor, current, null) ?: return
        object : Task.Backgroundable(current, "Reading local Hackage index", true) {
            private lateinit var index: HackageIndex

            override fun run(indicator: ProgressIndicator) {
                index = HackageIndex.read(Files.newInputStream(file.toNioPath()), indicator::checkCanceled)
            }

            override fun onSuccess() {
                if (current.isDisposed) return
                current.service<HackageCatalog>().index = index
                Messages.showInfoMessage(current, "Loaded ${index.size} packages for this project.", "Hackage")
            }

            override fun onThrowable(error: Throwable) {
                if (!current.isDisposed) Messages.showErrorDialog(current, "Cannot load the index: ${error.message}", "Hackage")
            }
        }.queue()
    }
}

internal fun choosePackage(project: Project, title: String): PackageVersion? {
    val index = project.service<HackageCatalog>().index
    if (index.size == 0) {
        Messages.showInfoMessage(project, "Run Tools → Load Local Hackage Index first.", "Hackage")
        return null
    }
    val query = Messages.showInputDialog(project, "Package name prefix:", title, null) ?: return null
    val results = index.search(query.trim())
    if (results.isEmpty()) {
        Messages.showInfoMessage(project, "No matching packages in the local index.", title)
        return null
    }
    val labels = results.map { it.dependency }.toTypedArray()
    val i = Messages.showChooseDialog(project, "Latest indexed versions (first 100 matches)", title, null, labels, labels.first())
    return results.getOrNull(i)
}

class AddDependencyAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.PSI_FILE)?.let {
            it.fileType == CabalFileType && it.name.endsWith(".cabal")
        } == true && e.getData(CommonDataKeys.EDITOR) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val current = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        if (file.fileType != CabalFileType || !file.name.endsWith(".cabal") || editor.isViewer) return
        val doc = editor.document
        val stamp = doc.modificationStamp
        val line = doc.getLineNumber(editor.caretModel.offset)
        val pkg = choosePackage(current, "Add Hackage Dependency") ?: return
        if (current.isDisposed || editor.isDisposed || !FileDocumentManager.getInstance().requestWriting(doc, current)) return
        if (stamp != doc.modificationStamp || !CabalDependencies.add(current, doc, line, pkg)) {
            Messages.showInfoMessage(current, "No changes. Check for duplicates, imports, tabs, braces, or a changed file. " +
                "Place the caret in a space-indented component.", "Hackage")
        }
    }
}
