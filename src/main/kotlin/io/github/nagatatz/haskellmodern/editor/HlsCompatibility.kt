package io.github.nagatatz.haskellmodern.editor

import com.intellij.execution.ExecutionException
import com.intellij.execution.process.ProcessOutput
import io.github.nagatatz.haskellmodern.lsp.HlsLocator.Located

internal object HlsCompatibility {
    private const val UNKNOWN = "Project GHC / HLS compatibility unknown."
    private val ghc = Regex("""ghc:\s+([0-9]+(?:\.[0-9]+){1,3})""")
    private val server = Regex("""haskell-language-server version: \S+ \(GHC: ([0-9]+(?:\.[0-9]+){1,3})\)(?: .*|$)""")

    /** The wrapper banner is its own build compiler, not the server it selects. */
    fun check(
        probe: ProcessOutput,
        locate: (String) -> Located?,
        execute: (Located, String) -> ProcessOutput,
    ): String {
        if (!probe.isExitCodeSet || probe.exitCode != 0 || probe.isCancelled || probe.isTimeout) return UNKNOWN
        val lines = probe.stdout.lines().map { it.trim() }
        val header = lines.indexOf("Tool versions in your project")
        if (header < 0) return UNKNOWN
        val version = lines.drop(header + 1).mapNotNull { ghc.matchEntire(it)?.groupValues?.get(1) }
            .singleOrNull() ?: return UNKNOWN
        val expected = "haskell-language-server-$version"
        val recovery = "Install HLS for GHC $version with ghcup in the project environment, " +
            "or select a supported project compiler. Check PATH and restart HLS."
        val selected = locate(expected) ?: locate("haskell-language-server")
            ?: return "Project GHC $version: could not find $expected or haskell-language-server. $recovery"
        val output = try {
            execute(selected, "--version")
        } catch (e: ExecutionException) {
            return "$UNKNOWN Could not start ${selected.targetPath}: ${e.message}"
        }
        val info = "Project GHC $version, server ${selected.targetPath}"
        if (output.isTimeout || output.isCancelled || output.exitCode != 0) return "$info: $UNKNOWN Check --version."
        val actual = server.matchEntire(output.stdout.trim())?.groupValues?.get(1) ?: return "$info: $UNKNOWN"
        return if (actual == version) "$info: matching GHC $actual."
        else "$info: GHC mismatch (HLS built for GHC $actual). $recovery"
    }
}
