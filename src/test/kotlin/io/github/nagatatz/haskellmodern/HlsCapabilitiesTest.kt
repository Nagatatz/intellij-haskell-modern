package io.github.nagatatz.haskellmodern

import com.intellij.platform.lsp.api.customization.LspCodeLensSupport
import com.intellij.platform.lsp.api.customization.LspDocumentSymbolSupport
import com.intellij.platform.lsp.api.customization.LspInlayHintSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.platform.lsp.api.customization.LspWorkspaceSymbolSupport
import io.github.nagatatz.haskellmodern.lsp.HaskellCustomization
import io.github.nagatatz.haskellmodern.lsp.HlsConfig
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import io.github.nagatatz.haskellmodern.settings.restartKey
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

    @Test fun effectiveEvalChangesRestartOnlyVisibleLenses() {
        val flags = listOf(false, true)
        val states = buildList {
            for (lenses in flags) for (eval in flags) for (overlay in listOf(null, false, true)) {
                val state = HaskellSettings.State().apply {
                    codeLensEnabled = lenses
                    evalEnabled = eval
                    if (overlay != null) extraHlsConfigJson = """{"plugin":{"eval":{"globalOn":$overlay}}}"""
                }
                add(state to (lenses to (lenses && (overlay ?: eval))))
            }
        }
        for ((before, old) in states) for ((after, new) in states) {
            assertEquals("$old → $new", old != new, before.restartKey() != after.restartKey())
        }
    }

    @Test fun extraSettingsAffectOnlyTheEvalPartOfTheRestartKey() {
        val state = HaskellSettings.State()
        val initial = state.restartKey()
        state.extraHlsConfigJson = """{"plugin":{"hlint":{"globalOn":false}}}"""
        assertEquals(initial, state.restartKey())
        state.extraHlsConfigJson = """{"haskell":{"plugin":{"eval":{"codeLensOn":false}}}}"""
        assertNotEquals(initial, state.restartKey())
        state.extraHlsConfigJson = """{"plugin":null}"""
        assertNotEquals(initial, state.restartKey())
    }

    @Test fun clientOptionsAndRestartPolicy() {
        val seed = 14026
        val random = Random(seed)
        val state = HaskellSettings.State()
        repeat(300) {
            val before = state.clientOptions()
            val previous = state.restartKey()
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
            val case = "seed=$seed iteration=$it change=$change"
            assertEquals(case, change < 5, before != state.clientOptions())
            val restart = change < 5 || (change == 5 && state.codeLensEnabled)
            assertEquals(case, restart, previous != state.restartKey())
        }
    }
}
