package io.github.nagatatz.haskellmodern

import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.process.NopProcessHandler
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.run.CabalCommand
import io.github.nagatatz.haskellmodern.run.CabalRepl
import io.github.nagatatz.haskellmodern.run.CabalRunConfiguration
import io.github.nagatatz.haskellmodern.run.CabalRunType
import org.jdom.Element

class CabalIntegrationTest : BasePlatformTestCase() {
    fun testConfigurationRoundTrip() {
        val type = ConfigurationTypeUtil.findConfigurationType(CabalRunType::class.java)
        val factory = type.configurationFactories.single()
        for (command in CabalCommand.entries) {
            val state = Element("configuration")
            val config = factory.createTemplateConfiguration(project) as CabalRunConfiguration
            config.directory = "sub directory"
            config.command = command
            config.target = "demo"
            config.arguments = "--verbose=1"
            config.checkConfiguration()
            config.writeExternal(state)
            val restored = factory.createTemplateConfiguration(project) as CabalRunConfiguration
            restored.readExternal(state)
            assertEquals(config.directory, restored.directory)
            assertEquals(config.command, restored.command)
            assertEquals(config.target, restored.target)
            assertEquals(config.arguments, restored.arguments)
        }
    }

    fun testReplActionsAndClosedSession() {
        for (action in listOf("StartRepl", "LoadFile", "SendSelection", "Type", "Info")) {
            assertNotNull(action, ActionManager.getInstance().getAction("Haskell.$action"))
        }
        val repl = project.service<CabalRepl>()
        val handler = NopProcessHandler()
        repl.attach(handler)
        handler.startNotify()
        handler.destroyProcess()
        assertFalse(repl.send(":type id\n"))
    }
}
