import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.getProgressIndicators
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

@Remote("com.intellij.openapi.progress.ProgressModel")
interface HoogleTaskProgress {
    fun getTitle(): String?
    fun isCancellable(): Boolean
    fun cancel()
}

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
        val tool = System.getenv("RUNNER_TEMP") + "/hoogle-test"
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
            invokeAction("ActivateHoogleToolWindow", false)
            val opened = checkNotNull(guessOpenedProject())
            for ((mode, expected) in listOf(
                "ok" to "Local index updated",
                "fail" to "Hoogle failed (exit code 1)",
                "stop" to "Hoogle failed (exit code 124)",
                "cancel" to "Update cancelled",
            )) {
                Files.writeString(Path.of("$tool.mode"), mode)
                ideFrame {
                    button("Update local index").click()
                }
                if (mode == "cancel") {
                    val marker = Path.of("$tool.updating")
                    val progress = (0..35).asSequence().mapNotNull { attempt ->
                        Thread.sleep(100)
                        val tasks = getProgressIndicators(opened).mapNotNull { it.second }
                            .map { cast(it, HoogleTaskProgress::class) }
                        if (attempt % 10 == 0) println("CHECK progress titles " + tasks.map { it.getTitle() })
                        tasks.firstOrNull { it.getTitle()?.contains("Hoogle") == true }
                    }.first()
                    check(progress.isCancellable())
                    for (attempt in 0..300) {
                        if (Files.exists(marker)) break
                        Thread.sleep(20)
                    }
                    check(Files.exists(marker))
                    Thread.sleep(50)
                    progress.cancel()
                    println("CHECK IDE progress cancellation requested")
                }
                ideFrame {
                    waitOneText(expected)
                }
                println("CHECK Hoogle $mode -> $expected")
                val process = ProcessBuilder(tool, "search", "--json", "--count=2", "map").start()
                check(process.inputStream.bufferedReader().readText().contains("map"))
                check(process.waitFor() == 0)
                println("CHECK Hoogle $mode map lookup succeeded")
            }
        }
        println("IDE stopped")
    }
}
