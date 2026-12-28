package io.github.nagatatz.haskellmodern

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.nagatatz.haskellmodern.hackage.HackageIndex
import io.github.nagatatz.haskellmodern.hackage.SourceDownload
import java.nio.file.Files
import java.nio.file.Path

class RealIndexTest : BasePlatformTestCase() {
    fun testHackage() {
        val index = HackageIndex.read(Files.newInputStream(Path.of(System.getenv("HACKAGE_INDEX"))))
        val pkg = index.search("spl").first { it.name == "split" }
        println("CHECK entries=${index.size} package=${pkg.dependency}")
        assertEquals("index package count", System.getenv("EXPECTED_NAMES").toInt(), index.size)
        val parent = Files.createTempDirectory("source test")
        val keep = Files.writeString(parent.resolve("keep.hs"), "keep")
        val download = SourceDownload.prepare(parent, pkg)
        val cmd = download.command(Path.of(System.getenv("TEST_CABAL")))
        val output = CapturingProcessHandler(cmd).runProcess(90000)
        assertEquals(output.stderr, 0, output.exitCode)
        val chosen = download.sources {}.first { it.endsWith("Data/List/Split.hs") }
        val source = download.resolve(chosen)!!
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source)!!
        val descriptor = OpenFileDescriptor(project, file)
        descriptor.navigate(true)
        val editor = FileEditorManager.getInstance(project).selectedTextEditor!!
        assertTrue(editor.document.text.contains("module Data.List.Split"))
        assertEquals("keep", Files.readString(keep))
        println("CHECK opened $chosen and existing file intact")
        FileEditorManager.getInstance(project).closeFile(file)
    }
}
