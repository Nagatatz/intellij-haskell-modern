import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.checkBox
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
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes

@EnabledIfEnvironmentVariable(named = "HASKELL_HINTS_UI", matches = "1")
class HlsHintsUiTest {
    private data class Options(val hints: Boolean = true, val lenses: Boolean = true, val eval: Boolean = true)

    private fun source(index: Int) = """
        module Main where

        -- >>> 40 + 2

        plus$index x = x + (1 :: Int)
        main :: IO ()
        main = print (let localValue = plus$index 41${if (index % 2 == 1) " > 0" else ""} in localValue)
    """.trimIndent() + "\n"

    private fun await(check: () -> Boolean): Boolean {
        repeat(60) {
            if (check()) return true
            Thread.sleep(500)
        }
        return check()
    }

    private fun JEditorUiComponent.matches(index: Int, options: Options): Boolean {
        val offset = source(index).indexOf("localValue") + "localValue".length
        val expectedType = if (index % 2 == 1) ":: Bool" else ":: Int"
        val hints = getInlayHints(false).filter { it.offset == offset }.map { it.text }
        val labels = getAllTexts { it.text.isNotBlank() }.map { it.text }
        val signatures = labels.filter { "plus$index :: Int -> Int" in it }
        val evaluations = labels.filter { "Evaluate" in it || "Refresh" in it }
        val blocks = editor.getInlayModel().getBlockElementsInRange(0, text.length).filterNotNull()
        val match = hints == (if (options.hints) listOf(expectedType) else emptyList()) &&
            (if (options.lenses) signatures.size == 1 else blocks.isEmpty()) &&
            evaluations.size == (if (options.lenses && options.eval) 1 else 0)
        if (match) println("CHECK $index $options offset=$offset hints=$hints signatures=$signatures eval=$evaluations")
        return match
    }

    @Test
    fun localTypesAndEval(@TempDir project: Path) {
        val file = project.resolve("Main.hs")
        Files.writeString(file, source(0))
        Files.writeString(project.resolve("hie.yaml"), "cradle:\n  direct:\n    arguments: [-i.]\n")
        val version = checkNotNull(System.getProperty("ide.test.version"))
        val context = Starter.newContext(
            "haskell-modern-hints",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
        PluginConfigurator(context).installPluginFromPath(Path.of(checkNotNull(System.getProperty("path.to.build.plugin"))))
        val states = listOf(Options(), Options(hints = false), Options(), Options(eval = false),
            Options(), Options(lenses = false), Options())
        context.runIdeWithDriver().useDriverAndCloseIde {
            waitForIndicators(5.minutes)
            println("IDE started: ${getProductVersion()}")
            openFile("Main.hs")
            for ((index, options) in states.withIndex()) {
                if (index > 0) {
                    invokeAction("ShowSettings", false)
                    ideFrame {
                        settingsDialog {
                            openTreeSettingsSection("Languages & Frameworks", "Haskell")
                            waitOneText("HLS executable:")
                            for ((label, enabled) in listOf(
                                "Show inlay hints" to options.hints,
                                "Show HLS code lenses" to options.lenses,
                                "Enable the HLS eval plugin" to options.eval,
                            )) {
                                val box = checkBox("//div[contains(@class, 'CheckBox') and contains(@accessiblename, '$label')]")
                                if (enabled) box.check() else box.uncheck()
                                check(box.isSelected() == enabled)
                            }
                            okButton.click()
                            waitNotFound()
                        }
                    }
                    waitForIndicators(5.minutes)
                }
                ideFrame {
                    codeEditor {
                        // Change both the top-level name and the local type to catch stale results.
                        if (index > 0) {
                            // Editing invalidates cached lenses and could mask a stale Evaluate link.
                            check(await { matches(index - 1, options) }) { "stale before edit: phase=$index $options" }
                            check(text == source(index - 1))
                            println("CHECK applied before edit: phase=$index $options")
                            text = source(index)
                        }
                        invokeAction("SaveAll")
                        check(await { matches(index, options) }) {
                            "phase=$index $options hints=${getInlayHints(false)} labels=${getAllTexts { it.text.isNotBlank() }.map { it.text }}"
                        }
                        check(text == source(index))
                    }
                }
            }
            ideFrame {
                codeEditor {
                    getAllTexts { "Evaluate" in it.text }.single().click()
                    val expected = source(states.lastIndex).replace("40 + 2\n", "40 + 2\n-- 42\n")
                    check(await { text == expected })
                    invokeAction("SaveAll")
                    check(await { Files.readString(file) == expected })
                    println("CHECK clicked Evaluate and saved exactly one -- 42")
                }
            }
        }
        println("IDE stopped")
    }
}
