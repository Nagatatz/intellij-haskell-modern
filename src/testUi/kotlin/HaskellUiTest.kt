import com.intellij.driver.sdk.guessOpenedProject
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes
import com.intellij.driver.sdk.getRunContentManager
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent

class HaskellUiTest {
    private fun await(seconds: Int, ready: () -> Boolean): Boolean {
        repeat(seconds) {
            Thread.sleep(1000)
            if (ready()) return true
        }
        return false
    }

    @Test
    fun cabalAndHoogle(@TempDir project: Path) {
        val source = """
            module Main where

            probeDouble :: Int -> Int
            probeDouble n = n * 2
            main :: IO ()
            main = print (map probeDouble [21, 52])
        """.trimIndent() + "\n"
        Files.writeString(project.resolve("Main.hs"), source)
        Files.writeString(project.resolve("sample.cabal"), """
            cabal-version: 2.4
            name: sample
            version: 0.1.0
            executable sample
              main-is: Main.hs
              build-depends: base
              default-language: Haskell2010
        """.trimIndent() + "\n")
        val version = checkNotNull(System.getProperty("ide.test.version"))
        val plugin = Path.of(checkNotNull(System.getProperty("path.to.build.plugin")))
        val context = Starter.newContext(
            "haskell-modern",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
        val tool = System.getenv("RUNNER_TEMP") + "/hoogle-test"
        PluginConfigurator(context).installPluginFromPath(plugin)
        println("Installed ${plugin.fileName} for IDEA $version")
        val results = linkedMapOf<String, Boolean>()
        context.runIdeWithDriver().useDriverAndCloseIde {
            waitForIndicators(5.minutes)
            println("IDE started: ${getProductVersion()}")
            invokeAction("ShowSettings", false)
            ideFrame {
                settingsDialog {
                    openTreeSettingsSection("Languages & Frameworks", "Haskell")
                    waitOneText("HLS executable:")
                    val backend = comboBox("//div[contains(@class, 'ComboBox') and contains(@accessiblename, 'Backend')]")
                    backend.selectItemContains("hoogle CLI")
                    val executable = textField("//div[contains(@class, 'TextField') and contains(@accessiblename, 'hoogle CLI')]")
                    executable.text = tool
                    println("CHECK Hoogle backend " + backend.getSelectedItem())
                    check(executable.text == tool)
                    okButton.click()
                    waitNotFound()
                }
            }
            openFile("Main.hs")
            waitForIndicators(5.minutes)
            val manager = getRunContentManager(checkNotNull(guessOpenedProject()))
            ideFrame {
                fun console() = xx("//div[@class='EditorComponentImpl']", JEditorUiComponent::class.java)
                    .list().map { it.text }.firstOrNull { it.contains("GHCi") || it.contains("cabal repl") }.orEmpty()
                fun send(action: String, expression: String) {
                    codeEditor {
                        click()
                        val start = text.indexOf(expression)
                        check(start >= 0)
                        moveCaretToOffset(start)
                        setSelection(start, start + expression.length)
                        check(getSelection() == expression)
                        invokeAction(action, false, component)
                    }
                }
                codeEditor {
                    check(text == source)
                    click()
                    invokeAction("Haskell.StartRepl", false, component)
                }
                try {
                    results["REPL"] = await(60) { console().contains("Ok,") && console().contains("loaded") }
                    println("CHECK REPL ${console().takeLast(490).lines()}")
                    if (results["REPL"] == true) {
                        val before = console().length
                        codeEditor {
                            click()
                            invokeAction("Haskell.LoadFile", false, component)
                        }
                        results["load"] = await(25) { console().drop(before).contains("loaded") }
                        send("Haskell.Type", "probeDouble")
                        results["type"] = await(12) { console().contains("probeDouble :: Int -> Int") }
                        send("Haskell.Info", "probeDouble")
                        results["info"] = await(12) { console().contains("Defined at") && console().contains("Main.hs") }
                        send("Haskell.SendSelection", "map probeDouble [21, 52]")
                        results["selection"] = await(12) { console().contains("[42,104]") }
                        println("CHECK after load, type, info, evaluation ${console().drop(before).takeLast(720).lines()}")
                    }
                } finally {
                    val descriptors = manager.getAllDescriptors().filter { it.getDisplayName().contains("Cabal REPL") }
                    println("CHECK Run tab ${descriptors.map { it.getDisplayName() }}")
                    val handler = checkNotNull(descriptors.single().getProcessHandler())
                    val repl = xx("//div[@class='EditorComponentImpl']", JEditorUiComponent::class.java)
                        .list().single { it.text.contains("GHCi, version") }
                    repl.click()
                    repl.moveCaretToOffset(repl.text.length)
                    keyboard { typeText(":quit") }
                    keyboard { enter() }
                    val exited = await(20) { handler.isProcessTerminated() }
                    val exitCode = handler.getExitCode()
                    println("CHECK :quit terminated=$exited code=$exitCode console=${console().takeLast(140).lines()}")
                    results["stopped"] = exited && exitCode == 0
                    if (!exited) handler.destroyProcess()
                }
                invokeAction("ActivateHoogleToolWindow", false)
                button("Update local index").click()
                results["generate"] = await(50) { hasText("Local index updated") }
                send("Haskell.SearchHoogle", "map")
                val calls = Path.of("$tool.calls")
                results["search"] = await(30) {
                    Files.exists(calls) && Files.readAllLines(calls).contains("search") && hasSubtext("map ::")
                }
                println("CHECK Hoogle results " + getAllTexts { it.text.contains("map ::") }.map { it.text.take(100) }.take(4))
                println("CHECK Hoogle calls " + Files.readAllLines(calls))
            }
        }
        println("IDE stopped")
        println("CHECK results $results")
        check(results.size == 8 && results.values.all { it }) { results.toString() }
    }
}
