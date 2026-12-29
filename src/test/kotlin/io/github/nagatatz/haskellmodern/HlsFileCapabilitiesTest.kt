package io.github.nagatatz.haskellmodern

import com.intellij.platform.lsp.api.customization.LspRenameSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensDisabled
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.lsp.HaskellCustomization
import io.github.nagatatz.haskellmodern.settings.HaskellSettings
import kotlin.random.Random

class HlsFileCapabilitiesTest : BasePlatformTestCase() {
    private fun files() = mapOf(
        "Main.hs" to true, "A.hs-boot" to true, "B.hsig" to true, "C.hsc" to true,
        "demo.cabal" to false, "cabal.project" to false, "notes.txt" to false,
    ).map { (name, haskell) -> myFixture.addFileToProject(name, "") to haskell }

    private fun checkFile(client: HaskellCustomization, file: PsiFile, haskell: Boolean, enabled: Boolean, case: String) {
        val message = "$case file=${file.name} semanticTokens=$enabled"
        val rename = client.renameCustomizer
        assertTrue(message, rename is LspRenameSupport)
        assertEquals(message, haskell, (rename as LspRenameSupport).shouldRunRename(file))

        val tokens = client.semanticTokensCustomizer
        if (enabled) {
            assertTrue(message, tokens is LspSemanticTokensSupport)
            assertEquals(message, haskell, (tokens as LspSemanticTokensSupport).shouldAskServerForSemanticTokens(file))
        } else {
            assertSame(message, LspSemanticTokensDisabled, tokens)
        }
    }

    fun testFilePolicyForAllSettings() {
        val files = files()
        for (mask in 0..15) {
            val settings = HaskellSettings.State().apply {
                semanticTokensEnabled = mask and 1 != 0
                inlayHintsEnabled = mask and 2 != 0
                codeLensEnabled = mask and 4 != 0
                evalEnabled = mask and 8 != 0
            }
            val client = HaskellCustomization(settings.clientOptions())
            for ((file, haskell) in files) {
                checkFile(client, file, haskell, settings.semanticTokensEnabled, "mask=$mask")
            }
        }
    }

    fun testSemanticToggleKeepsRenameAndPreviousClientPolicy() {
        val seed = 16029
        val random = Random(seed)
        val files = files()
        val state = HaskellSettings.State()
        repeat(300) { step ->
            val (file, haskell) = files.random(random)
            val enabled = state.semanticTokensEnabled
            val previous = HaskellCustomization(state.clientOptions())
            state.semanticTokensEnabled = !enabled
            state.inlayHintsEnabled = random.nextBoolean()
            state.codeLensEnabled = random.nextBoolean()
            val case = "seed=$seed step=$step"
            checkFile(previous, file, haskell, enabled, case)
            checkFile(HaskellCustomization(state.clientOptions()), file, haskell, !enabled, case)
        }
    }
}
