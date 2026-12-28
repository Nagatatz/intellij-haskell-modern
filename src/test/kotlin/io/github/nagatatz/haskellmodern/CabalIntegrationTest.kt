package io.github.nagatatz.haskellmodern

import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.NopProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import io.github.nagatatz.haskellmodern.run.CabalTestConsole
import io.github.nagatatz.haskellmodern.run.GhcFilter
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.run.CabalCommand
import io.github.nagatatz.haskellmodern.run.CabalRepl
import io.github.nagatatz.haskellmodern.run.CabalRunConfiguration
import io.github.nagatatz.haskellmodern.run.CabalRunType
import io.github.nagatatz.haskellmodern.run.GhcHyperlink
import io.github.nagatatz.haskellmodern.run.GhcLocation
import com.intellij.util.execution.ParametersListUtil
import org.jdom.Element
import java.nio.file.Path
import kotlin.random.Random

class CabalIntegrationTest : BasePlatformTestCase() {
    fun testConfigurationRoundTrip() {
        val type = ConfigurationTypeUtil.findConfigurationType(CabalRunType::class.java)
        val factory = type.configurationFactories.single()
        for (command in CabalCommand.entries) {
            val state = Element("configuration")
            val config = factory.createTemplateConfiguration(project) as CabalRunConfiguration
            config.directory = "sub directory"
            config.command = command
            config.target = "demo"
            config.arguments = "--verbose=1"
            config.checkConfiguration()
            config.writeExternal(state)
            val restored = factory.createTemplateConfiguration(project) as CabalRunConfiguration
            restored.readExternal(state)
            assertEquals(config.directory, restored.directory)
            assertEquals(config.command, restored.command)
            assertEquals(config.target, restored.target)
            assertEquals(config.arguments, restored.arguments)
        }
    }

    fun testLaunchProperties() {
        val type = ConfigurationTypeUtil.findConfigurationType(CabalRunType::class.java)
        val config = type.configurationFactories.single().createTemplateConfiguration(project) as CabalRunConfiguration
        val seed = 12126
        val random = Random(seed)
        for (operation in CabalCommand.entries) {
            repeat(100) { iteration ->
                val id = random.nextInt(100_000)
                val root = Path.of("cabal project $id", "pkg $iteration").toAbsolutePath()
                val exe = root.resolve("tool chain/cabal")
                val params = listOf("--", "space $id", "literal \"quote $id\"", "x;$iteration", "αβ")
                config.command = operation
                config.target = if (iteration % 2 == 0) "exe:demo$id" else ""
                config.arguments = ParametersListUtil.join(params)
                val expected = listOf(operation.name.lowercase()) + listOf(config.target).filter { it.isNotBlank() } +
                    (if (operation == CabalCommand.TEST) listOf("--test-show-details=always") else emptyList()) + params
                val line = config.createCommandLine(exe, root)
                val trace = "seed=$seed command=$operation iteration=$iteration"
                assertEquals(trace, exe.toString(), line.exePath)
                assertEquals(trace, root, line.workingDirectory)
                assertEquals(trace, expected, line.parametersList.list)
            }
        }
    }

    fun testDiagnosticCaretWithTabs() {
        val source = "module A where\n\tfoo = missing\n"
        val file = myFixture.configureByText("A.hs", source)
        val editor = myFixture.editor
        editor.settings.setTabSize(4)
        for (message in listOf("A.hs:2:15: error:", "A.hs:(2,15)-(3,1): error:")) {
            editor.caretModel.moveToOffset(0)
            val link = GhcHyperlink(file.virtualFile, checkNotNull(GhcLocation.parse(message)))
            link.descriptor(project).navigateIn(editor)
            assertEquals(message, source.indexOf("missing"), editor.caretModel.offset)
            assertEquals(message, 10, editor.caretModel.logicalPosition.column)
        }
    }

    fun testResultsPreserveConsoleAcrossOutputChunks() {
        val log = "Test suite demo: RUNNING...\ngroup\n  item: OK\nAll 1 tests passed (0.1s)\nTest suite demo: PASS"
        for (text in listOf("unrecognized output", log)) {
            val delegate = TextConsoleBuilderFactory.getInstance().createBuilder(project).console
            val console = CabalTestConsole(project, delegate, GhcFilter(Path.of(".")))
            Disposer.register(testRootDisposable, console)
            val process = NopProcessHandler()
            console.attachToProcess(process)
            process.startNotify()
            for (chunk in text.chunked(5)) process.notifyTextAvailable(chunk, ProcessOutputType.STDOUT)
            process.destroyProcess()
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            val split = console.component
            assertSame(delegate.component, split.secondComponent)
            if (text != log) {
                assertNull(split.firstComponent)
            } else {
                val tree = (split.firstComponent as JBScrollPane).viewport.view as Tree
                assertEquals("PASS 1  FAIL 0  PENDING 0", tree.model.root.toString())
                assertEquals("demo", tree.model.getChild(tree.model.root, 0).toString())
            }
        }
    }

    fun testReplActionsAndClosedSession() {
        for (action in listOf("StartRepl", "LoadFile", "SendSelection", "Type", "Info")) {
            assertNotNull(action, ActionManager.getInstance().getAction("Haskell.$action"))
        }
        val repl = project.service<CabalRepl>()
        val handler = NopProcessHandler()
        repl.attach(handler)
        handler.startNotify()
        handler.destroyProcess()
        assertFalse(repl.send(":type id\n"))
    }
}
