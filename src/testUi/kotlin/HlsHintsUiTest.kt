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

@EnabledIfEnvironmentVariable(named = "HINTS_EVENTS", matches = ".+")
class HlsHintsUiTest {
    private data class Options(val hints: Boolean = true, val lenses: Boolean = true, val eval: Boolean = true)

    private fun source(index: Int) = """
        module Main where

        -- >>> 40 + 2

        plus$index x = x + (1 :: Int)
        main :: IO ()
        main = print (let localValue = plus$index 41${if (index % 2 == 1) " > 0" else ""} in localValue)
    """.trimIndent() + "\n"

    private fun await(seconds: Int = 30, check: () -> Boolean): Boolean {
        repeat(seconds * 2) {
            if (check()) return true
            Thread.sleep(500)
        }
        return check()
    }

    private val events = Path.of(checkNotNull(System.getenv("HINTS_EVENTS")))

    // Require fresh HLS replies, then keep observing past the 500 ms debounce. A transient
    // disappearance during a restart is insufficient evidence for a disabled feature.
    private fun JEditorUiComponent.verifyState(index: Int, options: Options, session: String, start: Int) {
        var consecutive = 0
        check(await {
            val messages = Files.readAllLines(events).drop(start)
                .filter { it.startsWith("$session ") }.map { it.substringAfter(' ') }
            val lens = if (options.eval) "eval" else "no-eval"
            val lensesReady = if (options.lenses) lens in messages else "textDocument/codeLens" !in messages
            val hintsReady = if (options.hints) "hovered" in messages else "textDocument/hover" !in messages
            val correct = lensesReady && hintsReady && matches(index, options)
            consecutive = if (correct) consecutive + 1 else 0
            consecutive >= 4
        }) {
            "phase=$index $options session=$session events=${Files.readAllLines(events).drop(start)} " +
                "hints=${getInlayHints(false)} labels=${getAllTexts { it.text.isNotBlank() }.map { it.text }}"
        }
        check(text == source(index))
        println("CHECK stable $index $options session=$session hints=${getInlayHints(false)}")
    }

    private fun JEditorUiComponent.matches(index: Int, options: Options): Boolean {
        val offset = source(index).indexOf("localValue") + "localValue".length
        val expectedType = if (index % 2 == 1) ":: Bool" else ":: Int"
        val hints = getInlayHints(false).filter { it.offset == offset }.map { it.text }
        val labels = getAllTexts { it.text.isNotBlank() }.map { it.text }
        val signatures = labels.filter { "plus$index :: Int -> Int" in it }
        val evaluations = labels.filter { "Evaluate" in it || "Refresh" in it }
        val blocks = editor.getInlayModel().getBlockElementsInRange(0, text.length).filterNotNull()
        return hints == (if (options.hints) listOf(expectedType) else emptyList()) &&
            (if (options.lenses) signatures.size == 1 else blocks.isEmpty()) &&
            evaluations.size == (if (options.lenses && options.eval) 1 else 0)
    }

    @Test
    fun localTypesAndEval(@TempDir project: Path) {
        val file = project.resolve("Main.hs")
        Files.writeString(file, source(0))
        val lib = project.resolve("Lib.hs")
        // A slow module: right after an edit HLS still answers hover from its previous analysis.
        val filler = (1..1200).joinToString("") { "data D$it = A$it Int | B$it String deriving (Show, Read, Eq, Ord)\n" }
        Files.writeString(lib, "module Lib where\nanswer = (42 :: Int)\n$filler")
        val consumer = "module Use where\nimport Lib (answer)\nvalue = let copy = answer in copy\n"
        Files.writeString(project.resolve("Use.hs"), consumer)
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
            var start = Files.readAllLines(events).size
            openFile("Main.hs")
            for ((index, options) in states.withIndex()) {
                if (index > 0) {
                    start = Files.readAllLines(events).size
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
                check(await { Files.readAllLines(events).drop(start).any { it.endsWith(" ready") } })
                val session = Files.readAllLines(events).drop(start).last { it.endsWith(" ready") }.substringBefore(' ')
                ideFrame {
                    codeEditor {
                        // Change both the top-level name and the local type to catch stale results.
                        if (index > 0) {
                            // Editing invalidates cached lenses and could mask a stale Evaluate link.
                            verifyState(index - 1, options, session, start)
                            println("CHECK applied before edit: phase=$index $options")
                            start = Files.readAllLines(events).size
                            text = source(index)
                        }
                        invokeAction("SaveAll")
                        verifyState(index, options, session, start)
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
            // Only the imported file changes. Keep Use.hs open and check its unedited buffer.
            for (type in listOf("Int", "Bool")) {
                openFile("Lib.hs")
                ideFrame {
                    codeEditor {
                        if (type == "Bool") {
                            text = "module Lib where\nanswer = True\n$filler"
                            invokeAction("SaveAll")
                            check(await { "answer = True" in Files.readString(lib) })
                        } else {
                            // Do not wait like this after the edit: it would hide a stale first reply.
                            check(await { getAllTexts { it.text == "answer :: $type" }.isNotEmpty() })
                        }
                    }
                }
                openFile("Use.hs")
                ideFrame {
                    codeEditor {
                        val offset = consumer.indexOf("copy") + "copy".length
                        fun expect(type: String, state: String) {
                            check(await(60) {
                                getInlayHints(false).filter { it.offset == offset }.map { it.text } == listOf(":: $type")
                            }) { "expected $type in $state Use.hs, got ${getInlayHints(false)}" }
                            check(text == consumer)
                            println("CHECK $state unedited Use.hs copy :: $type")
                        }
                        expect(type, "reopened")
                        if (type == "Bool") {
                            // Outlast the hover requests from reopening Use.hs (about 62 s); they would also see the change.
                            Thread.sleep(75_000)
                            // Reload Lib.hs in its hidden tab. Use.hs stays visible, so no tab switch refreshes it.
                            Files.writeString(lib, "module Lib where\nanswer = (42 :: Int)\n$filler")
                            invokeAction("Synchronize")
                            expect("Int", "visible")
                        }
                    }
                }
            }
        }
        println("IDE stopped")
    }
}
