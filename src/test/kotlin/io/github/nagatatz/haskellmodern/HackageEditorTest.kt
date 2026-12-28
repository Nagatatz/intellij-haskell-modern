package io.github.nagatatz.haskellmodern

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.hackage.CabalDependencies
import io.github.nagatatz.haskellmodern.hackage.HackageCatalog
import io.github.nagatatz.haskellmodern.hackage.HackageIndex
import io.github.nagatatz.haskellmodern.hackage.PackageVersion
import kotlin.random.Random

class HackageEditorTest : BasePlatformTestCase() {
    private val pkg = PackageVersion("text", listOf(2, 1, 2))

    fun testCompletionFromLocalIndex() {
        assertNotNull(ActionManager.getInstance().getAction("Haskell.AddDependency"))
        assertNotNull(ActionManager.getInstance().getAction("Haskell.LoadHackageIndex"))
        val catalog = project.service<HackageCatalog>()
        catalog.index = indexOfPackages("aeson/2.2/aeson.cabal", "aeson-pretty/0.8/aeson-pretty.cabal")
        try {
            for (input in listOf("build-depends: aes", "build-depends: base,\n    aes", "build-depends:\n    base\n    , aes",
                "import: defaults\n  build-depends: aes")) {
                myFixture.configureByText("demo.cabal", "library\n  $input<caret>")
                val choices = myFixture.completeBasic().orEmpty().map { it.lookupString }
                assertTrue(input, choices.containsAll(listOf("aeson", "aeson-pretty")))
                myFixture.lookup?.hideLookup(true)
            }
            for (body in listOf("other-modules: aes", "build-depends: base >= aes", "-- build-depends: aes", "build-depends: base\n    aes")) {
                myFixture.configureByText("demo.cabal", "library\n  $body<caret>")
                assertFalse(body, myFixture.completeBasic().orEmpty().any { it.lookupString == "aeson" })
                myFixture.lookup?.hideLookup(true)
            }
        } finally {
            catalog.index = HackageIndex.EMPTY
        }
    }

    fun testSharedAndContinuedFields() {
        val shared = "common shared\n  build-depends: base\nlibrary\n  import: shared\n  build-depends: x\nexecutable app\n  import: shared"
        myFixture.configureByText("demo.cabal", shared)
        for (line in listOf(0, 1, 2, 4, 5)) {
            assertFalse(CabalDependencies.add(project, myFixture.editor.document, line, pkg))
            myFixture.checkResult(shared)
        }
        val note = "library\n  x-note:\n    build-depends: text\n    import: defaults\n"
        myFixture.configureByText("demo.cabal", note + "  build-depends: base")
        val doc = myFixture.editor.document
        assertEquals(null, CabalDependencies.prefix(doc, doc.getLineEndOffset(2)))
        assertTrue(CabalDependencies.add(project, doc, 0, pkg))
        myFixture.checkResult(note + "  build-depends: text >= 2.1.2 && < 2.2, base")
        assertFalse(CabalDependencies.add(project, doc, 0, pkg))
    }

    fun testEveryCaretLineAroundStanzaBoundary() {
        val first = "library\n  build-depends: base"
        val last = "executable app\n  main-is: Main.hs\n  build-depends: base"
        val before = "$first\n\n-- CLI dependencies\n   \n  -- note\n$last\n"
        for (line in before.lines().indices) {
            myFixture.configureByText("demo.cabal", before)
            val changed = CabalDependencies.add(project, myFixture.editor.document, line, pkg)
            val expected = when (line) {
                0, 1 -> before.replaceFirst("base", "${pkg.dependency}, base")
                6, 7, 8 -> before.replace(last, last.replace("base", "${pkg.dependency}, base"))
                else -> before
            }
            assertEquals("line=$line", expected != before, changed)
            myFixture.checkResult(expected)
        }
    }

    fun testStanzaAndUndo() {
        val before = "library\n  build-depends: text\nexecutable app\n  build-depends:\n    base,\n    bytestring\n  main-is: Main.hs"
        val file = myFixture.configureByText("demo.cabal", before)
        val doc = myFixture.editor.document
        assertTrue(CabalDependencies.add(project, doc, 4, pkg))
        myFixture.checkResult(before.replace("    base,", "    text >= 2.1.2 && < 2.2,\n    base,"))
        assertFalse(CabalDependencies.add(project, doc, 4, pkg))
        val manager = UndoManager.getInstance(project)
        val editor = FileEditorManager.getInstance(project).getSelectedEditor(file.virtualFile)
        assertNotNull(editor)
        assertTrue(manager.isUndoAvailable(editor))
        manager.undo(editor)
        myFixture.checkResult(before)
    }

    fun testRejectUncertainAndDuplicateEdits() {
        for (body in listOf("build-depends: text >= 1", "build-depends: base,\n    text:lib",
            "if flag(dev)\n    build-depends: text", "import: deps", "build-depends: base\n  build-depends: foo",
            "other-modules: Foo\n}", "build-depends:\tbase")) {
            val before = "library\n  $body"
            myFixture.configureByText("demo.cabal", before)
            assertFalse(before, CabalDependencies.add(project, myFixture.editor.document, 1, pkg))
            myFixture.checkResult(before)
        }
    }

    fun testLayoutsAndIdempotence() {
        val random = Random(15228)
        repeat(50) {
            val spaces = " ".repeat(random.nextInt(1, 8))
            val field = listOf("build-depends: base", "build-depends:", "build-depends:\n$spaces  , base",
                "other-modules: A", "build-depends: text-short -- note").random(random)
            val prefix = "name: demo\nlibrary\n"
            val suffix = "\ntest-suite tests\n  build-depends: base"
            val before = "$prefix$spaces$field$suffix"
            myFixture.configureByText("demo.cabal", before)
            val doc = myFixture.editor.document
            val trace = "seed=15228 input=$before"
            assertTrue(trace, CabalDependencies.add(project, doc, 1, pkg))
            assertTrue(trace, doc.text.startsWith(prefix) && doc.text.endsWith(suffix))
            assertTrue(trace, doc.text.contains(pkg.dependency))
            assertFalse(trace, CabalDependencies.add(project, doc, 1, pkg))
        }
    }
}
