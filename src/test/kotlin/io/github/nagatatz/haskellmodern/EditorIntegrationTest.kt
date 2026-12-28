package io.github.nagatatz.haskellmodern

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.impl.TemplateSettings
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.editor.HaskellTemplateContext

class EditorIntegrationTest : BasePlatformTestCase() {
    private fun complete(name: String, before: String, target: String, expected: String) {
        myFixture.configureByText(name, before)
        val choices = myFixture.completeBasic()
        if (!choices.isNullOrEmpty()) {
            val choice = choices.first { it.lookupString == target }
            myFixture.lookup.currentItem = choice
            myFixture.finishLookup('\t')
        }
        myFixture.checkResult(expected)
    }

    fun testCabalCompletion() {
        complete("demo.cabal", "library\n  build-dep<caret>", "build-depends: ", "library\n  build-depends: ")
        complete("cabal.project", "packag<caret>", "packages: ", "packages: ")
    }

    fun testPragmaCompletion() {
        complete("Main.hs", "{-# LANGUAGE OverloadedStr<caret> #-}", "OverloadedStrings", "{-# LANGUAGE OverloadedStrings #-}")
        complete("Main.hs", "{-# OPTIONS_GHC -Wno-unused-im<caret> #-}", "-Wno-unused-imports", "{-# OPTIONS_GHC -Wno-unused-imports #-}")
    }

    fun testRegisteredTemplatesAndAction() {
        val context = HaskellTemplateContext()
        for (key in listOf("hsmod", "hsinst", "hslang")) {
            assertNotNull(key, TemplateSettings.getInstance().getTemplate(key, "Haskell"))
        }
        fun applicable(name: String, text: String): Boolean {
            val file = myFixture.configureByText(name, text)
            val editor = myFixture.editor
            val offset = editor.caretModel.offset
            return context.isInContext(TemplateActionContext.create(file, editor, offset, offset, false))
        }
        assertTrue(applicable("Main.hs", "<caret>main = pure ()"))
        assertFalse(applicable("Main.hs", "-- <caret>comment"))
        assertFalse(applicable("Main.hs", "x = \"<caret>hello\""))
        assertFalse(applicable("p.cabal", "<caret>name: p"))
        assertNotNull(ActionManager.getInstance().getAction("Haskell.Toolchain"))
    }
}
