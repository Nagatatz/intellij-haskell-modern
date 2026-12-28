package io.github.nagatatz.haskellmodern

import com.intellij.execution.ExecutionException
import com.intellij.execution.process.ProcessOutput
import io.github.nagatatz.haskellmodern.editor.Suggestions
import io.github.nagatatz.haskellmodern.editor.Toolchain
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Path
import kotlin.random.Random

class EditorSupportTest {
    @Test fun cabalFieldBoundaries() {
        assertTrue("packages: " in Suggestions.cabal("cabal.project.local", "pack", "")!!.items)
        assertTrue("license: " in Suggestions.cabal("demo.cabal", "lic", "")!!.items)
        assertTrue("build-depends: " in Suggestions.cabal("demo.cabal", "  build-de", "", "library")!!.items)
        assertNull(Suggestions.cabal("cabal.project.freeze", "", ""))
        assertNull(Suggestions.cabal("demo.cabal", "name", ": sample"))
        val seed = 13026
        val random = Random(seed)
        repeat(300) {
            val spaces = " ".repeat(random.nextInt(0, 12))
            val word = (0..random.nextInt(16)).map { ('a'..'z').random(random) }.joinToString("")
            val line = spaces + listOf("-- ", "name: ", "executable ").random(random) + word
            assertNull("seed=$seed line=$line", Suggestions.cabal("demo.cabal", line, ""))
        }
    }

    @Test fun pragmaBoundaries() {
        assertEquals("Over", Suggestions.pragma("{-# LANGUAGE GADTs,\n Over")?.prefix)
        assertEquals("-Wno-u", Suggestions.pragma("{-# OPTIONS_GHC -Wall -Wno-u")?.prefix)
        assertNull(Suggestions.pragma("{-# INLINE foo"))
        assertNull(Suggestions.pragma("{-# LANGUAGE GADTs #-}"))
    }

    @Test fun probeModel() {
        // All combinations of tool identity, wrapper name and lookup success.
        for (tool in listOf("GHC", "HLS", "Cabal")) {
            for (name in listOf("haskell-language-server-wrapper", "haskell-language-server-wrapper.exe", "other")) {
                for (found in listOf(false, true)) {
                    val located = if (found) HlsLocator.Located(Path.of(name), name, false) else null
                    val calls = mutableListOf<String>()
                    val result = Toolchain.report(tool, located) { _, arg ->
                        calls.add(arg)
                        ProcessOutput("version 1\n", "", 0, false, false)
                    }
                    val expected = when {
                        !found -> emptyList()
                        tool == "HLS" && name != "other" -> listOf("--version", "--probe-tools")
                        else -> listOf("--version")
                    }
                    assertEquals("$tool $name $found", expected, calls)
                    assertTrue(result.contains(if (found) "version 1" else "Not found"))
                }
            }
        }
    }

    @Test fun configuredPathFailureIsDistinctFromAutomaticLookup() {
        val path = "/remote tools/invalid-path"
        val failed = Toolchain.report("HLS", null, " $path ") { _, _ -> error("No probe expected") }
        assertTrue(failed.contains("Cannot resolve configured path: $path"))
        assertTrue(failed.contains("Haskell settings"))
        assertFalse(failed.contains("Not found on PATH"))
        val automatic = Toolchain.report("HLS", null, " ") { _, _ -> error("No probe expected") }
        assertTrue(automatic.contains("Not found on PATH"))
        assertFalse(automatic.contains("configured path"))
    }

    @Test fun reportsToolFailures() {
        val path = "haskell-language-server-wrapper"
        val located = HlsLocator.Located(Path.of(path), path, false)
        val failed = Toolchain.report("HLS", located) { _, _ -> throw ExecutionException("not executable") }
        assertTrue(failed.contains("not executable"))
        val nonzero = Toolchain.report("HLS", located) { _, _ -> ProcessOutput("", "failed to locate ghc", 1, false, false) }
        assertTrue(nonzero.contains("failed to locate ghc"))
        assertTrue(nonzero.contains("Exit code: 1"))
        val timeout = Toolchain.report("HLS", located) { _, _ -> ProcessOutput("", "", -1, true, false) }
        assertTrue(timeout.contains("Timed out"))
        assertFalse(timeout.contains("--probe-tools"))
    }
}
