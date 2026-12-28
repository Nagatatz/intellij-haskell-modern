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
            println("IDE started: $productVersion")
            invokeAction("ShowSettings", false)
            ideFrame {
                settingsDialog {
                    openTreeSettingsSection(arrayOf("Languages & Frameworks", "Haskell"))
                    waitOneText("HLS executable:")
                    println("Haskell settings opened")
                    cancelButton.click()
                    waitNotFound()
                }
            }
            openFile("Main.hs")
            ideFrame {
                codeEditor {
                    check(text == source)
                    text = source + "main = print 42\n"
                    check(text == source + "main = print 42\n")
                    println("Edited Main.hs")
                }
            }
        }
        println("IDE stopped")
    }
}
