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

class HaskellUiTest {
    @Test
    fun settingsAndEditor(@TempDir project: Path) {
        val source = "module Main where\n"
        Files.writeString(project.resolve("Main.hs"), source)
        Files.writeString(project.resolve("hie.yaml"), "cradle:\n  direct:\n    arguments: [-i.]\n")
        Files.writeString(project.resolve("Lib.hs"), "module Lib where\nanswer :: Int\nanswer = 42\n")
        val version = checkNotNull(System.getProperty("ide.test.version"))
        val plugin = Path.of(checkNotNull(System.getProperty("path.to.build.plugin")))
        val context = Starter.newContext(
            "haskell-modern",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
        val settings = Files.createDirectories(context.paths.configDir.resolve("options"))
        val tool = System.getenv("RUNNER_TEMP") + "/hoogle-test"
        Files.writeString(settings.resolve("haskell-modern.xml"),
            """<application><component name="HaskellModernSettings"><option name="hoogleMode" value="CLI"/><option name="hoogleCliPath" value="$tool"/></component></application>""")
        PluginConfigurator(context).installPluginFromPath(plugin)
        println("Installed ${plugin.fileName} for IDEA $version")
        context.runIdeWithDriver().useDriverAndCloseIde {
            waitForIndicators(5.minutes)
            println("IDE started: ${getProductVersion()}")
            invokeAction("ShowSettings", false)
            ideFrame {
                settingsDialog {
                    openTreeSettingsSection("Languages & Frameworks", "Haskell")
                    waitOneText("HLS executable:")
                    println("Haskell settings opened")
                    cancelButton.click()
                    waitNotFound()
                }
            }
            var diagnosed = false
            var navigated = false
            openFile("Main.hs")
            ideFrame {
                codeEditor {
                    check(text == source)
                    text = source + "main = print 42\n"
                    check(text == source + "main = print 42\n")
                    println("Edited Main.hs")
                    text = source + "import Lib\nmain = print missingAnswer\n"
                    for (i in 0 until 50) {
                        Thread.sleep(1000)
                        val highlights = getAllHighlights().map { it.getDescription() }
                        if (highlights.any { it?.contains("missingAnswer") == true }) {
                            diagnosed = true
                            println("CHECK HLS diagnosis: $highlights")
                            break
                        }
                        if (i == 49) println("CHECK No diagnostic: $highlights")
                    }
                    text = source + "import Lib\nmain = print answer\n"
                    invokeAction("SaveAll")
                    Thread.sleep(3500)
                    moveCaretToOffset(text.lastIndexOf("answer") + 1)
                    invokeAction("GotoDeclaration", false)
                    Thread.sleep(3000)
                }
                codeEditor {
                    navigated = text.startsWith("module Lib where")
                    println("CHECK go to definition: " + text.lines().first())
                }
            }
            invokeAction("ActivateHoogleToolWindow", false)
            ideFrame {
                button("Update local index").click()
                waitOneText("Local index updated")
                println("CHECK Hoogle window generated the local index")
                check(ProcessBuilder(tool, "search", "--json", "--count=2", "map").start().inputStream.bufferedReader().readText().contains("map"))
                println("CHECK Hoogle map lookup succeeded")
            }
            check(diagnosed && navigated) { "HLS diagnosis=$diagnosed navigation=$navigated" }
        }
        println("IDE stopped")
    }
}
