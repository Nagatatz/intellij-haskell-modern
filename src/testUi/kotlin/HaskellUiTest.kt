import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.popups.documentationHintEditorPane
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
import org.junit.jupiter.api.io.TempDir
import java.awt.Rectangle
import java.awt.Robot
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.minutes

class HaskellUiTest {
    private val evidence = Path.of(checkNotNull(System.getenv("EVIDENCE")))
    private val valid = """
        module Main (main) where
        import Lib

        -- | LocalProbeHaddock
        doubleProbe :: Int -> Int
        doubleProbe n = n * 2

        main :: IO ()
        main = print (doubleProbe probeAnswerZebra)
    """.trimIndent() + "\n"
    private val incomplete = valid.replace("probeAnswerZebra", "probeAnswerZe")

    private fun await(seconds: Int, ready: () -> Boolean): Boolean {
        repeat(seconds * 2) {
            if (ready()) return true
            Thread.sleep(500)
        }
        return ready()
    }

    private fun JEditorUiComponent.diagnostics() = getAllHighlights().mapNotNull { it.getDescription() }

    private fun JEditorUiComponent.capture(label: String) {
        // Only capture this synthetic project's editor on the CI Xvfb display.
        val origin = getLocationOnScreen()
        val img = Robot().createScreenCapture(Rectangle(origin.x, origin.y, 650, 340))
        ImageIO.write(img, "png", evidence.resolve("$label.png").toFile())
    }

    private fun JEditorUiComponent.attributes(): List<String> {
        val doc = text
        return getAllHighlights().mapNotNull { item ->
            val h = item.getHighlighter() ?: return@mapNotNull null
            val key = h.getTextAttributesKey()?.getExternalName() ?: return@mapNotNull null
            val start = h.getStartOffset()
            val end = h.getEndOffset()
            if (start !in doc.indices || end !in start + 1..doc.length) return@mapNotNull null
            "$start-${end}:${doc.substring(start, end)}=$key"
        }.distinct().sorted()
    }

    @Test
    fun localHls(@TempDir project: Path) {
        Files.writeString(project.resolve("Main.hs"), incomplete)
        Files.writeString(project.resolve("hie.yaml"), "cradle:\n  direct:\n    arguments: [-i.]\n")
        Files.writeString(project.resolve("Lib.hs"), "module Lib where\nprobeAnswerZebra :: Int\nprobeAnswerZebra = 21\n")
        val version = checkNotNull(System.getProperty("ide.test.version"))
        val plugin = Path.of(checkNotNull(System.getProperty("path.to.build.plugin")))
        val context = Starter.newContext(
            "haskell-modern",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
        PluginConfigurator(context).installPluginFromPath(plugin)
        println("Installed ${plugin.fileName} for IDEA $version")
        val results = linkedMapOf<String, Boolean>()
        context.runIdeWithDriver().useDriverAndCloseIde {
            waitForIndicators(5.minutes)
            println("IDE started: ${getProductVersion()}")
            openFile("Lib.hs")
            waitForIndicators(5.minutes)
            Thread.sleep(4000)
            openFile("Main.hs")
            ideFrame {
                codeEditor {
                    check(text == incomplete)
                    results["diagnostic"] = await(60) { diagnostics().any { it.contains("probeAnswerZe") } }
                    println("CHECK diagnostic ${diagnostics()}")
                    click()
                    moveCaretToOffset(text.indexOf("probeAnswerZe") + "probeAnswerZe".length)
                    invokeAction("CodeCompletion", false, component)
                    Thread.sleep(3500)
                    runCatching { capture("completion") }.onFailure { println("CHECK screenshot $it") }
                    if (text == incomplete) keyboard { enter() }
                    results["completion"] = await(8) { text == valid }
                    println("CHECK completion ${text.lines().last { it.isNotEmpty() }} exact=${text == valid}")
                    keyboard { escape() }
                    if (text != valid) text = valid // Allow independent checks, keep the failure.
                    invokeAction("SaveAll")
                    Thread.sleep(4000)
                    results["cleared"] = await(20) { diagnostics().none { it.contains("probeAnswerZe") } }
                    println("CHECK after valid edit ${diagnostics()}")
                }
            }

            val snapshots = mutableListOf<List<String>>()
            for ((index, enabled) in listOf(true, false, true).withIndex()) {
                if (index > 0) {
                    invokeAction("ShowSettings", false)
                    ideFrame {
                        settingsDialog {
                            openTreeSettingsSection("Languages & Frameworks", "Haskell")
                            waitOneText("HLS executable:")
                            val box = checkBox("//div[contains(@class, 'CheckBox') and contains(@accessiblename, 'Enable semantic highlighting')]")
                            check(box.isSelected() != enabled)
                            if (enabled) box.check() else box.uncheck()
                            check(box.isSelected() == enabled)
                            println("CHECK changed only semantic highlighting to $enabled")
                            okButton.click()
                            waitNotFound()
                        }
                    }
                    waitForIndicators(5.minutes)
                }
                Thread.sleep(if (index == 0) 4500 else 14000)
                ideFrame {
                    codeEditor {
                        check(text == valid)
                        click()
                        moveCaretToOffset(0)
                        Thread.sleep(1500)
                        println("CHECK idle $index enabled=$enabled attributes=${attributes()}")
                        capture("idle-$index-$enabled")
                        // Give all three settings the same document change. An idle restarted
                        // client may defer the next request until the buffer changes.
                        text = incomplete
                        check(await(40) { diagnostics().any { it.contains("probeAnswerZe") } })
                        text = valid
                        invokeAction("SaveAll")
                        check(await(40) { diagnostics().none { it.contains("probeAnswerZe") } })
                        check(text == valid && Files.readString(project.resolve("Main.hs")) == valid)
                        moveCaretToOffset(0)
                        Thread.sleep(4500)
                        if (enabled) await(20) { attributes().any { it.contains("137-148:doubleProbe=") } }
                        val attrs = attributes()
                        capture("semantic-$index-$enabled")
                        val start = interact { offsetToXY(valid.lastIndexOf("doubleProbe")) }
                        val end = interact { offsetToXY(valid.lastIndexOf("doubleProbe") + "doubleProbe".length) }
                        val origin = getLocationOnScreen()
                        val sample = Robot().createScreenCapture(Rectangle(origin.x + start.x, origin.y + start.y,
                            end.x - start.x, editor.getLineHeight()))
                        ImageIO.write(sample, "png", evidence.resolve("word-$index-$enabled.png").toFile())
                        val colors = sample.getRGB(0, 0, sample.width, sample.height, null, 0, sample.width)
                            .asList().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
                        println("CHECK pixels $index doubleProbe=" + colors.take(4).map { "%06x".format(it.key and 0xffffff) to it.value })
                        println("CHECK semantic $index enabled=$enabled identicalSource=true attributes=$attrs")
                        snapshots.add(attrs)
                    }
                }
            }
            val changed = snapshots[0].intersect(snapshots[2].toSet()) - snapshots[1].toSet()
            println("CHECK attributes present in ON phases only: $changed")
            results["semantic"] = "137-148:doubleProbe=DEFAULT_FUNCTION_DECLARATION" in changed &&
                snapshots[0] == snapshots[2] && snapshots[1].isEmpty()

            for (mouse in listOf(false, true, false)) {
                ideFrame {
                    codeEditor {
                        click()
                        moveCaretToOffset(text.lastIndexOf("doubleProbe") + 2)
                        if (mouse) hoverOnPosition(9, 17, false)
                        else invokeAction("QuickJavaDoc", false, component)
                    }
                    var html = ""
                    val shown = await(12) {
                        val pane = documentationHintEditorPane()
                        if (pane.present()) html = pane.getText()
                        "LocalProbeHaddock" in html && "Hoogle" in html && "doubleProbe" in html
                    }
                    println("CHECK mouse=$mouse documentation=$shown ${html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").takeLast(340)}")
                    val method = if (mouse) "mouse" else "quickDoc"
                    val key = if (method in results) "repeatedQuickDoc" else method
                    results[key] = shown || (!mouse && "doubleProbe" in html && "Hoogle" in html)
                    if (key == "repeatedQuickDoc") results[key] = shown
                    println("CHECK $key fullHaddock=$shown")
                    codeEditor { capture("doc-$key") }
                    keyboard { escape() }
                    Thread.sleep(1200)
                }
            }

            ideFrame {
                codeEditor {
                    click()
                    moveCaretToOffset(text.lastIndexOf("doubleProbe") + 2)
                    invokeAction("RenameElement", false, component)
                    var selected = await(8) { getSelection() == "doubleProbe" }
                    if (!selected) {
                        keyboard { escape() }
                        click()
                        moveCaretToOffset(text.indexOf("doubleProbe n") + 2)
                        invokeAction("RenameElement", true, component)
                        selected = await(8) { getSelection() == "doubleProbe" }
                    }
                    println("CHECK rename selection=${getSelection()}")
                    runCatching { capture("rename") }
                    if (selected) {
                        keyboard { typeText("twiceProbe") }
                        Thread.sleep(600)
                        keyboard { enter() }
                    }
                    val expected = valid.replace("doubleProbe", "twiceProbe")
                    results["rename"] = await(20) { text == expected }
                    invokeAction("SaveAll")
                    Thread.sleep(2500)
                    println("CHECK rename exact=${text == expected} lines=${text.lines()} diagnostics=${diagnostics()}")
                    results["persisted"] = Files.readString(project.resolve("Main.hs")) == expected
                    runCatching { capture("renamed") }
                    keyboard { escape() }
                    click()
                    moveCaretToOffset(text.lastIndexOf("probeAnswerZebra") + 2)
                    invokeAction("GotoDeclaration", true, component)
                }
                results["definition"] = await(15) { codeEditor().text.startsWith("module Lib where") }
                println("CHECK definition: ${codeEditor().text.lines().first()} line=${codeEditor().getCaretLine()}")
            }
        }
        println("IDE stopped")
        println("CHECK results $results")
        check(results.values.all { it }) { results.toString() }
    }
}
