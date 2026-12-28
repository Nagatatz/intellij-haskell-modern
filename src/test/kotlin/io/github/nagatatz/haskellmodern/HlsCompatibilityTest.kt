package io.github.nagatatz.haskellmodern

import com.intellij.execution.process.ProcessOutput
import io.github.nagatatz.haskellmodern.editor.HlsCompatibility
import io.github.nagatatz.haskellmodern.editor.Toolchain
import io.github.nagatatz.haskellmodern.lsp.HlsLocator.Located
import org.junit.Assert.*
import io.github.nagatatz.haskellmodern.lsp.HlsLocator
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import kotlin.random.Random

class HlsCompatibilityTest {
    private fun located(name: String) = Located(Path.of(name), name, false)
    private fun output(text: String, exit: Int = 0) = ProcessOutput(text, "", exit, false, false)
    private fun banner(ghc: String) = "haskell-language-server version: 2.14.0.0 (GHC: $ghc) (PATH: /tools/hls)"
    private fun probe(ghc: String) = banner("9.10.3") + "\nTool versions found on the PATH\nghc: 9.14.2\n" +
        "Tool versions in your project\nghc:            $ghc\n"

    @get:Rule val folder = TemporaryFolder()

    @Test fun loginPathDoesNotFallBackToIdePath() {
        val bin = folder.newFolder("ghcup bin")
        val login = folder.newFolder("login")
        val ide = folder.newFolder("ide")
        val name = "haskell-language-server-9.10.3"
        val real = login.resolve(name).apply { writeText(""); setExecutable(true) }
        val other = ide.resolve(name).apply { writeText(""); setExecutable(true) }
        fun find(path: String) = HlsLocator.searchPath(path, name, false, folder.root.path, ::located)?.exe?.normalize()
        assertEquals(real.toPath(), find("$bin:$login"))
        assertEquals(other.toPath(), find("$ide:$login"))
        assertNull(find(bin.toString()))
        assertEquals(real.toPath(), find("$bin:./login:$ide"))
        assertEquals(other.toPath(), find("ide:login"))
        val preferred = bin.resolve(name).apply { writeText(""); setExecutable(true) }
        assertEquals(preferred.toPath(), find("$bin:$login"))
        val windows = mutableListOf<String>()
        HlsLocator.searchPath("C:\\ghcup;D:\\tools", name, true, "C:\\app") { windows.add(it); null }
        assertEquals(listOf("C:\\ghcup\\$name.exe", "D:\\tools\\$name.exe"), windows)
    }

    @Test fun selectionModel() {
        // All pairs of absent, same, different, unreadable and failed probes, plus no project compiler.
        val values = listOf(null, "9.10.3", "9.14.2", "?", "failed")
        for (project in listOf("9.10.3", "unknown")) for (specific in values) for (fallback in values) {
            val calls = mutableListOf<String>()
            val selected = specific ?: fallback
            val report = HlsCompatibility.check(output(probe(project)), { name ->
                calls.add(name)
                (if (name == "haskell-language-server-9.10.3") specific else fallback)?.let(::located)
            }) { tool, flag ->
                assertEquals("--version", flag)
                assertEquals(selected, tool.targetPath)
                if (selected == "failed") output(banner("9.14.2"), 1) else output(banner(tool.targetPath))
            }
            val trace = "$specific $fallback $project $report"
            if (project == "unknown") assertTrue(trace, calls.isEmpty())
            else assertEquals(trace, if (specific == null) 2 else 1, calls.size)
            assertEquals(trace, project != "unknown" && selected == "9.14.2", "mismatch" in report)
            assertEquals(trace, project != "unknown" && selected == project, "matching GHC" in report)
            assertEquals(trace, project != "unknown" && (selected == null || selected == "9.14.2"), "restart HLS" in report)
        }
    }

    @Test fun wrapperCompilerIsIgnored() {
        val seed = 14228
        val random = Random(seed)
        repeat(250) { i ->
            val project = "9.${random.nextInt(1, 19)}.${random.nextInt(100)}"
            val server = if (i % 2 == 0) project else "$project.1"
            val wrapper = located("haskell-language-server-wrapper")
            val report = Toolchain.report("HLS", wrapper, candidate = { located(it) }) { tool, flag ->
                when {
                    flag == "--probe-tools" -> output(probe(project))
                    tool == wrapper -> output(banner("9.10.3"))
                    else -> output(banner(server))
                }
            }
            assertEquals("seed=$seed project=$project server=$server report=$report", project != server, "mismatch" in report)
        }
    }
}
