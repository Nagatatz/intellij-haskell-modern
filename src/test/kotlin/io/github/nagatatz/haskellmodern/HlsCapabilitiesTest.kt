package io.github.nagatatz.haskellmodern

import com.intellij.platform.lsp.api.customization.LspCodeLensSupport
import com.intellij.platform.lsp.api.customization.LspDocumentSymbolSupport
import com.intellij.platform.lsp.api.customization.LspInlayHintSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.platform.lsp.api.customization.LspWorkspaceSymbolSupport
import io.github.nagatatz.haskellmodern.lsp.HaskellCustomization
import io.github.nagatatz.haskellmodern.lsp.HlsConfig
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class HlsCapabilitiesTest {
    @Test fun allCapabilityCombinations() {
        for (mask in 0..15) {
            val s = HaskellSettings.State().apply {
                semanticTokensEnabled = mask and 1 != 0
                inlayHintsEnabled = mask and 2 != 0
                codeLensEnabled = mask and 4 != 0
                evalEnabled = mask and 8 != 0
            }
            val client = HaskellCustomization(s.clientOptions())
            assertEquals(s.semanticTokensEnabled, client.semanticTokensCustomizer is LspSemanticTokensSupport)
            assertEquals(s.inlayHintsEnabled, client.inlayHintCustomizer is LspInlayHintSupport)
            assertEquals(s.codeLensEnabled, client.codeLensCustomizer is LspCodeLensSupport)
            assertTrue((client.documentSymbolCustomizer as LspDocumentSymbolSupport).structureViewSupport)
            assertTrue(client.workspaceSymbolCustomizer is LspWorkspaceSymbolSupport)
            assertEquals(s.evalEnabled, HlsConfig.haskellSection(s).getAsJsonObject("plugin")
                .getAsJsonObject("eval")["globalOn"].asBoolean)
        }
    }

    @Test fun serverSettingsDoNotRequireClientRestart() {
        val seed = 14026
        val random = Random(seed)
        val state = HaskellSettings.State()
        repeat(300) {
            val before = state.clientOptions()
            val change = random.nextInt(7)
            when (change) {
                0 -> state.hlsPath += "x"
                1 -> state.hlsExtraArgs += "x"
                2 -> state.inlayHintsEnabled = !state.inlayHintsEnabled
                3 -> state.codeLensEnabled = !state.codeLensEnabled
                4 -> state.semanticTokensEnabled = !state.semanticTokensEnabled
                5 -> state.evalEnabled = !state.evalEnabled
                6 -> state.hlintEnabled = !state.hlintEnabled
            }
            assertEquals("seed=$seed iteration=$it change=$change", change < 5, before != state.clientOptions())
        }
    }
}
