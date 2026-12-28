package io.github.nagatatz.haskellmodern

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.impl.TemplateSettings
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.project.Project
import io.github.nagatatz.haskellmodern.editor.ToolchainAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.editor.HaskellTemplateContext

class EditorIntegrationTest : BasePlatformTestCase() {
    private fun complete(name: String, before: String, target: String, expected: String, key: Char = '\t') {
        myFixture.configureByText(name, before)
        val choices = myFixture.completeBasic()
        if (!choices.isNullOrEmpty()) {
            val choice = choices.first { it.lookupString == target }
            myFixture.lookup.currentItem = choice
            myFixture.finishLookup(key)
        }
        myFixture.checkResult(expected)
    }

    fun testCabalCompletion() {
        complete("demo.cabal", "synops<caret>", "synopsis: ", "synopsis: ")
        complete("demo.cabal", "library\n  build-dep<caret>", "build-depends: ", "library\n  build-depends: ")
        complete("demo.cabal", "flag demo\n  manu<caret>", "manual: ", "flag demo\n  manual: ")
        complete("demo.cabal", "custom-setup\n  setup-dep<caret>", "setup-depends: ", "custom-setup\n  setup-depends: ")
        complete("cabal.project", "packag<caret>", "packages: ", "packages: ")
    }

    fun testFieldSuggestionsAreAbsentInValuesAndOtherContexts() {
        fun absent(file: String, text: String, field: String) {
            myFixture.configureByText(file, text)
            val choices = myFixture.completeBasic().orEmpty()
            assertFalse(text, choices.any { it.lookupString == "$field: " })
            assertFalse(text, myFixture.editor.document.text.contains("$field: "))
            myFixture.lookup?.hideLookup(true)
        }
        for (section in listOf("flag demo", "custom-setup", "source-repository head", "unknown")) {
            absent("demo.cabal", "$section\n  build-dep<caret>", "build-depends")
        }
        absent("demo.cabal", "library {\n  build-dep<caret>\n}", "build-depends")
        absent("demo.cabal", "library {\n  ghc-options: -DEND=}\nsynops<caret>\n}", "synopsis")
        absent("demo.cabal", "library {\n  ghc-options:\n    -DEND=}\nsynops<caret>\n}", "synopsis")
        absent("demo.cabal", "library {\n  ghc-options: -Wall -- note\n  build-dep<caret>\n}", "build-depends")
        complete("demo.cabal", "library {\n  ghc-options: -DSTART={\n}\nsynops<caret>",
            "synopsis: ", "library {\n  ghc-options: -DSTART={\n}\nsynopsis: ")
        absent("demo.cabal", "library\n{\nsynops<caret>\n}", "synopsis")
        absent("demo.cabal", "library\n  if flag(x) {\n    build-dep<caret>\n  }", "build-depends")
        absent("cabal.project", "package demo {\n  flags<caret>\n}", "flags")
        complete("demo.cabal", "library { }\n-- {\nexecutable demo\n  main-i<caret>",
            "main-is: ", "library { }\n-- {\nexecutable demo\n  main-is: ")
        absent("demo.cabal", "library\n  main-i<caret>", "main-is")
        absent("demo.cabal", "executable demo\n  exposed-mod<caret>", "exposed-modules")
        absent("cabal.project", "source-repository-package\n  packag<caret>", "packages")
        absent("demo.cabal", "library\n  build-depends:\n    ghc-opt<caret>", "ghc-options")
        absent("demo.cabal", "description:\n  library for parsing\n  ghc-opt<caret>", "ghc-options")
        absent("demo.cabal", "library\n  build-depends:\n    type<caret>", "type")
        absent("demo.cabal", "library\n  build-depends: base,\n    -- comment\n\n    type<caret>", "type")
        absent("demo.cabal", "description:\n  library for parsing\n  type<caret>", "type")
        absent("demo.cabal", "description:\n  if enabled\n    type<caret>", "type")
        absent("demo.cabal", "description:\n  example: demo\n  type<caret>", "type")
        absent("demo.cabal", "x-demo2:\n  if enabled\n  type<caret>", "type")
        absent("demo.cabal", "library\n  -- type<caret>", "type")
        absent("demo.cabal", "library\n  build-depends: type<caret>", "type")
        absent("cabal.project", "packages:\n  packag<caret>", "packages")
        absent("cabal.project.freeze", "packag<caret>", "packages")
        absent("Main.hs", "  type<caret>", "type")
        complete("demo.cabal", "library\n  build-depends:\n    base\n  ghc-opt<caret>",
            "ghc-options: ", "library\n  build-depends:\n    base\n  ghc-options: ")
        complete("demo.cabal", "description: text\nlibrary\n  buildable: True\n  if flag(demo)\n    ghc-opt<caret>",
            "ghc-options: ", "description: text\nlibrary\n  buildable: True\n  if flag(demo)\n    ghc-options: ")
    }

    fun testToolchainActionRequiresATrustedProject() {
        var trusted = false
        var starts = 0
        val action = object : ToolchainAction() {
            override fun trusted(project: Project) = trusted
            override fun probe(current: Project) { starts++ }
        }
        fun invoke(context: DataContext, allowed: Boolean) {
            val event = AnActionEvent.createEvent(action, context, Presentation(), "test", ActionUiKind.NONE, null)
            action.update(event)
            assertEquals(allowed, event.presentation.isVisible)
            assertEquals(allowed, event.presentation.isEnabled)
            action.actionPerformed(event)
        }
        val context = SimpleDataContext.getProjectContext(project)
        invoke(DataContext.EMPTY_CONTEXT, false)
        invoke(context, false)
        assertEquals(0, starts)
        trusted = true
        invoke(context, true)
        assertEquals(1, starts)
    }

    fun testCompletionResumesAfterIndentedProse() {
        for (content in listOf("library {", "if flag(example) {", "{", "  example: {", "executable a {")) {
            val before = "description:\n  $content\n"
            complete("demo.cabal", before + "synops<caret>", "synopsis: ", before + "synopsis: ")
        }
        val text = "description: notes\n\n  -- comment\n  library {\nlibrary\n  "
        complete("demo.cabal", text + "build-dep<caret>", "build-depends: ", text + "build-depends: ")
    }

    fun testPragmaCompletion() {
        complete("Main.hs", "{-# LANGUAGE OverloadedStr<caret> #-}", "OverloadedStrings", "{-# LANGUAGE OverloadedStrings #-}")
        complete("Main.hs", "{-# OPTIONS_GHC -Wno-unused-im<caret> #-}", "-Wno-unused-imports", "{-# OPTIONS_GHC -Wno-unused-imports #-}")
    }

    fun testPragmaCompletionWithinWords() {
        complete("Main.hs", "{-# LANGUAGE OverloadedStr<caret>ings #-}", "OverloadedStrings",
            "{-# LANGUAGE OverloadedStrings #-}", '\n')
        complete("Main.hs", "{-# LANGUAGE Overloaded<caret>Strings, GADTs #-}", "OverloadedLabels",
            "{-# LANGUAGE OverloadedLabels, GADTs #-}", '\n')
        complete("Main.hs", "{-# OPTIONS_GHC -Wno-<caret>unused-imports -Wall #-}", "-Wno-orphans",
            "{-# OPTIONS_GHC -Wno-orphans -Wall #-}", '\n')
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
