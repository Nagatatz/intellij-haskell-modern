import com.intellij.driver.sdk.ui.components.elements.checkBox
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
        val source = "module Main where\nimport Lib\n\n-- >>> 40 + 2\n\naddOne x = x + (1 :: Int)\nmain = print (addOne answer)\n"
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
            openFile("Lib.hs")
            Thread.sleep(4000)
            openFile("Main.hs")
            var evaluated = false
            val enabledTexts = mutableListOf<String>()
            val disabledTexts = mutableListOf<String>()
            for (enabled in listOf(false, true)) {
                invokeAction("ShowSettings", false)
                ideFrame {
                    settingsDialog {
                        openTreeSettingsSection("Languages & Frameworks", "Haskell")
                        waitOneText("HLS executable:")
                        for (label in listOf("Show inlay hints", "Show HLS code lenses", "Enable the HLS eval plugin", "Enable semantic highlighting")) {
                            val box = checkBox("//div[contains(@class, 'CheckBox') and contains(@accessiblename, '$label')]")
                            if (enabled) box.check() else box.uncheck()
                            check(box.isSelected() == enabled)
                            println("CHECK $label $enabled")
                        }
                        okButton.click()
                        waitNotFound()
                    }
                }
                waitForIndicators(5.minutes)
                Thread.sleep(10500)
                ideFrame {
                    codeEditor {
                        val hints = runCatching { getInlayHints(false) }.getOrNull()
                        val labels = getAllTexts { it.text.isNotBlank() }
                        val drawn = labels.map { it.text }.filter { it.length < 110 }.take(90)
                        if (enabled) enabledTexts.addAll(drawn) else disabledTexts.addAll(drawn)
                        println("CHECK enabled=$enabled rendered: $drawn")
                        println("CHECK enabled=$enabled hints: $hints")
                        val blocks = runCatching {
                            editor.getInlayModel().getBlockElementsInRange(0, text.length).filterNotNull()
                        }.onFailure { println("CHECK blocks " + it.javaClass.simpleName) }.getOrDefault(emptyList())
                        println("CHECK enabled=$enabled block offsets: " + blocks.map { it.getOffset() })
                        if (enabled) {
                            val eval = labels.firstOrNull { it.text.contains("Evaluate", true) || it.text.contains("Refresh", true) }
                            if (eval != null) eval.click()
                            else blocks.firstOrNull { it.getOffset() in text.indexOf("-- >>>") until text.indexOf("addOne") }?.let { clickInlay(it) }
                            Thread.sleep(8000)
                            evaluated = text.contains("-- 42")
                            println("CHECK evaluated=$evaluated comment lines " + text.lines().filter { it.startsWith("--") })
                        }
                    }
                }
            }
            println("CHECK added labels " + (enabledTexts - disabledTexts.toSet()))
            check(evaluated) { "No evaluated -- 42 result" }
        }
        println("IDE stopped")
    }
}
