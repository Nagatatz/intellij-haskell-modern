package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.run.CabalCommand
import io.github.nagatatz.haskellmodern.run.CabalProject
import io.github.nagatatz.haskellmodern.run.GhcLocation
import io.github.nagatatz.haskellmodern.run.ReplInput
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import kotlin.random.Random

class CabalRunTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun exhaustiveThreeDirectoryModel() {
        // Independent specification: nearest project, otherwise nearest package.
        // Each of the three levels independently has neither marker, either, or both.
        for (mask in 0 until 64) {
            val root = folder.newFolder("case-$mask").toPath()
            val child = Files.createDirectory(root.resolve("pkg"))
            val start = Files.createDirectory(child.resolve("src"))
            val levels = listOf(start, child, root)
            fun project(level: Int) = mask and (1 shl level) != 0
            fun pkg(level: Int) = mask and (8 shl level) != 0
            for ((index, directory) in levels.withIndex()) {
                if (project(index)) Files.createFile(directory.resolve("cabal.project"))
                if (pkg(index)) Files.createFile(directory.resolve("p.cabal"))
            }
            val answer = levels.indices.firstOrNull(::project) ?: levels.indices.firstOrNull(::pkg)
            assertEquals("mask=$mask", answer?.let { levels[it].toRealPath() }, CabalProject.find(root, start))
        }
    }

    @Test fun doesNotEscapeTheIdeProject() {
        val outside = folder.root.toPath()
        Files.createFile(outside.resolve("cabal.project"))
        val root = folder.newFolder("repo").toPath()
        assertNull(CabalProject.find(root, root))
        assertNull(CabalProject.find(root, root.resolve("..")))
        Files.createDirectory(root.resolve("fake.cabal"))
        assertNull(CabalProject.find(root, root))
    }

    @Test fun separatesTargetsAndProgramArgumentsWithoutAShell() {
        for (command in CabalCommand.entries) {
            val details = if (command == CabalCommand.TEST) listOf("--test-show-details=always") else emptyList()
            assertEquals(listOf(command.name.lowercase()) + details, command.arguments("", ""))
            assertEquals(listOf(command.name.lowercase(), "exe:demo") + details + listOf("--", "hello world", ";", "echo"),
                command.arguments("exe:demo", """-- "hello world" ; echo"""))
            assertThrows(IllegalArgumentException::class.java) { command.arguments(" --help", "") }
        }
    }

    @Test fun ghcLocationProperties() {
        val seed = 12026
        val random = Random(seed)
        repeat(500) {
            val path = listOf("src/A.hs", "test space/Foo.hs-boot", "C:\\dir\\X.hsc", "src/A.hsig").random(random)
            val row = random.nextInt(1, Int.MAX_VALUE)
            val col = random.nextInt(1, Int.MAX_VALUE)
            val text = "  $path:$row:$col-28: error:"
            val location = checkNotNull(GhcLocation.parse(text)) { "seed=$seed input=$text" }
            assertEquals("seed=$seed input=$text", path, location.path)
            assertEquals(row - 1, location.line)
            assertEquals(col - 1, location.column)
            assertEquals("$path:$row:$col", text.substring(location.range))
        }
        for (line in listOf("unknown", "A.hs:0:2:", "A.hs:1:0:", "A.hs:99999999999999:2:")) {
            assertNull(line, GhcLocation.parse(line))
        }
    }

    @Test fun diagnosticOffsetsMatchExpandedPrefix() {
        val seed = 12226
        val random = Random(seed)
        repeat(500) {
            val tokens = List(random.nextInt(50)) { listOf("a", "λ", "𐐀", "\t", " ").random(random) }
            val prefix = tokens.joinToString("")
            val column = tokens.fold(0) { size, token -> if (token == "\t") (size / 8 + 1) * 8 else size + 1 }
            val loc = checkNotNull(GhcLocation.parse("A.hs:1:${column + 1}:"))
            assertEquals("seed=$seed prefix=$prefix", prefix.length, loc.sourceOffset(prefix + "missing"))
        }
    }

    @Test fun framesReplInput() {
        assertEquals(":{\nlet x = 1\n    y = 2\n:}\n", ReplInput.SELECTION.command("let x = 1\n    y = 2"))
        assertEquals(":load \"C:\\\\dir space\\\\A\\\"B.hs\"\n", ReplInput.LOAD.command("C:\\dir space\\A\"B.hs"))
        assertEquals(":info Data.Map.insert\n", ReplInput.INFO.command("Data.Map.insert"))
        assertEquals(":type (<$>)\n", ReplInput.TYPE.command("(<$>)"))
        for (mode in ReplInput.entries) {
            assertNull(mode.command("  "))
            assertNull(mode.command("x\n :}\n:quit"))
            assertNull(mode.command("x\r:quit"))
        }
    }
}
