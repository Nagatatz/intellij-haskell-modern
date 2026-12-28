import com.intellij.driver.sdk.ui.components.common.toolwindows.structureToolWindow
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
        Files.writeString(project.resolve("Lib.hs"), "module Lib where\nanswer :: Int\nanswer = 42\nhaskellModernSymbol :: Int\nhaskellModernSymbol = 17\n")
        val version = checkNotNull(System.getProperty("ide.test.version"))
        val plugin = Path.of(checkNotNull(System.getProperty("path.to.build.plugin")))
        val context = Starter.newContext(
            "haskell-modern",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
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
            openFile("Lib.hs")
            waitForIndicators(5.minutes)
            Thread.sleep(5000)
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
                    Thread.sleep(6500)
                    println("CHECK after edit " + getAllHighlights().map { it.getDescription() })
                    println("CHECK editor hints " + runCatching { getInlayHints(false) }.getOrNull())
                    click()
                    moveCaretToOffset(text.lastIndexOf("answer") + 1)
                    println("CHECK caret on answer")
                    invokeAction("GotoDeclaration", true, component)
                    Thread.sleep(8000)
                }
                codeEditor {
                    navigated = text.startsWith("module Lib where")
                    println("CHECK go to definition: " + text.lines().first())
                }
            }
            invokeAction("ActivateStructureToolWindow", false)
            Thread.sleep(4000)
            ideFrame {
                val target = if (navigated) "answer" else "main"
                val paths = runCatching {
                    structureToolWindow().waitAndGetStructureTree(target) { it.text.contains(target) }.collectExpandedPathsAsStrings()
                }.onFailure { println("CHECK structure error " + it.javaClass.simpleName) }.getOrNull()
                println("CHECK Structure paths $paths")
            }
            openFile("Main.hs")
            Thread.sleep(1500)
            ideFrame {
                codeEditor {
                    check(text.startsWith("module Main where"))
                    click()
                    invokeAction("GotoSymbol", false, component)
                }
                Thread.sleep(2000)
                keyboard { typeText("haskellModernSymbol") }
                Thread.sleep(4500)
                keyboard { enter() }
                Thread.sleep(3500)
                codeEditor {
                    val module = text.lines().first()
                    println("CHECK Navigate Symbol from Main.hs -> $module at line " + getCaretLine())
                    check(module == "module Lib where")
                    check(getCaretLine() in 3..5)
                }
            }
            check(diagnosed && navigated) { "HLS diagnosis=$diagnosed navigation=$navigated" }
        }
        println("IDE stopped")
    }
}
