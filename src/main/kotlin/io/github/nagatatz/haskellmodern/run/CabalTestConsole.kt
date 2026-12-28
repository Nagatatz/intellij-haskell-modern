package io.github.nagatatz.haskellmodern.run

import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.execution.ui.ConsoleView
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

internal class CabalTestConsole(
    private val project: Project,
    private val console: ConsoleView,
    private val filter: GhcFilter,
) : ConsoleView by console {
    private val split by lazy { JBSplitter(false, 0.35f).apply { secondComponent = console.component } }
    @Volatile private var disposed = false

    override fun getComponent() = split

    override fun dispose() {
        disposed = true
        Disposer.dispose(console)
    }

    override fun attachToProcess(processHandler: ProcessHandler) {
        console.attachToProcess(processHandler)
        processHandler.addProcessListener(object : ProcessAdapter() {
            // Keep the underlying console independent of the capture limit.
            private val output = StringBuilder()

            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                if (ProcessOutputType.isStdout(outputType)) {
                    output.append(event.text, 0, minOf(event.text.length, 2_000_000 - output.length))
                }
            }

            override fun processTerminated(event: ProcessEvent) {
                val results = CabalResults.parse(output.toString())
                if (results.isEmpty()) return
                ApplicationManager.getApplication().invokeLater {
                    if (!disposed && !project.isDisposed) split.firstComponent = JBScrollPane(tree(results))
                }
            }
        }, this)
    }

    internal fun tree(results: List<CabalResult>): Tree {
        val counts = Outcome.entries.joinToString("  ") { state -> "$state ${results.count { it.outcome == state }}" }
        val root = DefaultMutableTreeNode(counts)
        val groups = mutableMapOf<Pair<DefaultMutableTreeNode, String>, DefaultMutableTreeNode>()
        for (result in results) {
            var parent = root
            for (group in result.path) {
                parent = groups.getOrPut(parent to group) { DefaultMutableTreeNode(group).also(parent::add) }
            }
            parent.add(DefaultMutableTreeNode(Leaf(result)))
        }
        val tree = Tree(DefaultTreeModel(root))
        fun navigate() {
            val node = tree.lastSelectedPathComponent as? DefaultMutableTreeNode ?: return
            val text = (node.userObject as? Leaf)?.result?.location ?: return
            filter.applyFilter(text, text.length)?.firstHyperlinkInfo?.navigate(project)
        }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && tree.getPathForLocation(e.x, e.y) != null) navigate()
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) navigate()
            }
        })
        tree.expandRow(0)
        return tree
    }

    private class Leaf(val result: CabalResult) {
        override fun toString() = "${result.outcome}  ${result.name}" + (result.location?.let { "  ($it)" } ?: "")
    }
}
