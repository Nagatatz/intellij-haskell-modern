import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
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
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes

@EnabledIfEnvironmentVariable(named = "HLS_ROUTE_PROJECT", matches = ".+")
class HlsRouteUiTest {
    @Test
    fun diagnosticsAndDefinition() {
        val project = Path.of(checkNotNull(System.getenv("HLS_ROUTE_PROJECT")))
        val file = project.resolve("Main.hs")
        val original = Files.readString(file)
        val fixed = original.replace("routeMissing", "routeAnswer")
        val lib = Files.readString(project.resolve("Lib.hs"))
        val events = project.resolveSibling("events")
        check(original != fixed && !Files.exists(events))

        fun checkpoints() = if (Files.exists(events)) Files.readAllLines(events) else emptyList()
        fun await(step: String, displayed: () -> Boolean) {
            repeat(120) {
                if (step in checkpoints() && displayed()) {
                    println("CHECK $step in HLS and IDEA")
                    return
                }
                Thread.sleep(500)
            }
            error("Timed out waiting for $step. HLS checkpoints: ${checkpoints()}")
        }

        val version = checkNotNull(System.getProperty("ide.test.version"))
        val context = Starter.newContext(
            "haskell-modern-route",
            TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(version),
        )
        PluginConfigurator(context).installPluginFromPath(Path.of(checkNotNull(System.getProperty("path.to.build.plugin"))))
        context.runIdeWithDriver().useDriverAndCloseIde {
            waitForIndicators(5.minutes)
            println("IDE started: ${getProductVersion()} (Linux local)")
            openFile("Main.hs")
            ideFrame {
                codeEditor {
                    check(text == original)
                    fun hasError() = getAllHighlights().any { it.getDescription()?.contains("routeMissing") == true }
                    await("diagnostic") { hasError() }
                    text = fixed
                    invokeAction("SaveAll")
                    await("clear") { !hasError() && text == fixed && Files.readString(file) == fixed }
                    click()
                    moveCaretToOffset(text.indexOf("routeAnswer") + 2)
                    invokeAction("GotoDeclaration", true, component)
                }
                await("lib") { codeEditor().text == lib && codeEditor().getCaretLine() == 3 }
            }
        }
        println("IDE stopped")
    }
}
