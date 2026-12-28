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
        val source = "module Main where\nimport Data.List.Split (splitOn)\nmain = print (splitOn \",\" \"a,b\")\n"
        Files.writeString(project.resolve("Main.hs"), source)
        val db = checkNotNull(System.getenv("SPLIT_DB"))
        val pkg = checkNotNull(System.getenv("SPLIT_ID"))
        Files.writeString(project.resolve("hie.yaml"), "cradle:\n  direct:\n    arguments: [-i., -package-db, '$db', -package-id, '$pkg']\n")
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
            openFile("Main.hs")
            var diagnosed = false
            ideFrame {
                codeEditor {
                    check(text == source)
                    text = source.replace("print (splitOn", "missingAnswer (splitOn")
                    for (i in 0 until 45) {
                        Thread.sleep(1000)
                        val errors = getAllHighlights().map { it.getDescription() }
                        if (errors.any { it?.contains("missingAnswer") == true }) {
                            diagnosed = true
                            println("CHECK HLS diagnosis $errors")
                            break
                        }
                        if (i == 44) println("CHECK No diagnostic $errors")
                    }
                    text = source
                    invokeAction("SaveAll")
                    Thread.sleep(7000)
                    println("CHECK accepted split " + getAllHighlights().map { it.getDescription() })
                    click()
                    moveCaretToOffset(text.lastIndexOf("splitOn") + 1)
                    invokeAction("GotoDeclaration", true, component)
                    Thread.sleep(8000)
                }
                codeEditor {
                    val header = text.lines().firstOrNull { it.startsWith("module ") }
                    println("CHECK external module=$header line=" + getCaretLine())
                    check(diagnosed)
                    check(header?.contains("Data.List.Split") == true)
                }
            }
        }
        println("IDE stopped")
    }
}
