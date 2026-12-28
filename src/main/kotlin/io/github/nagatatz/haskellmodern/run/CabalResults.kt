package io.github.nagatatz.haskellmodern.run

internal enum class Outcome { PASS, FAIL, PENDING }

internal data class CabalResult(
    val path: List<String>,
    val name: String,
    val outcome: Outcome,
    val location: String? = null,
)

/** Parse complete, non-interleaved Cabal suites. Unknown/truncated logs stay in the console. */
internal object CabalResults {
    private val start = Regex("""Test suite (.+): RUNNING\.\.\.""")
    private val ansi = Regex("""\x1b\[[0-9;]*m""")
    private val specSummary = Regex("""(\d+) examples?, (\d+) failures?(?:, (\d+) pending)?""")
    private val tastySummary = Regex("""(?:All |\d+ out of )(\d+) tests? (?:passed|failed).*""")
    private val spec = Regex("""(.+?) (?:\[(✔|✓|✘|✗|‐|-)\]|FAILED \[(\d+)\])(?: \[\d+\])?""")
    private val tasty = Regex("""(.+):\s+(OK|FAIL|SKIP|PENDING)(?:\s+.*)?""")
    private val numbered = Regex("""(\d+)\) .*""")
    private val lineOnly = Regex("""(.+\.(?:hs|lhs|hsc):\d+):""")

    fun parse(output: String): List<CabalResult> = buildList {
        var suite: String? = null
        val lines = mutableListOf<String>()
        for (raw in output.lineSequence()) {
            val line = ansi.replace(raw, "").trimEnd()
            if (line.isEmpty()) continue
            val header = start.matchEntire(line)
            when {
                header != null -> {
                    suite = header.groupValues[1]
                    lines.clear()
                }
                suite == null -> continue
                line == "Test suite $suite: PASS" || line == "Test suite $suite: FAIL" -> {
                    addAll(parseSuite(suite, lines))
                    suite = null
                }
                line.length > 8192 || lines.size >= 50000 -> suite = null
                else -> lines.add(line)
            }
        }
    }

    private fun parseSuite(suite: String, lines: List<String>): List<CabalResult> {
        val last = lines.lastOrNull() ?: return emptyList()
        val summary = specSummary.matchEntire(last)
        val total = (summary ?: tastySummary.matchEntire(last))?.groupValues?.get(1)?.toIntOrNull()
            ?: return emptyList()
        val failures = lines.indexOf("Failures:")
        val locations = mutableMapOf<Int, String>()
        if (summary != null && failures >= 0) {
            for (i in failures + 2 until lines.size) {
                val n = numbered.matchEntire(lines[i].trimStart())?.groupValues?.get(1)?.toIntOrNull() ?: continue
                location(lines[i - 1])?.let { locations[n] = it }
            }
        }
        val results = mutableListOf<CabalResult>()
        val groups = mutableListOf<Pair<Int, String>>()
        var failed = 0
        var detailIndent: Int? = null
        for ((i, line) in lines.withIndex()) {
            if (i == failures || line.startsWith("Finished in ") || i == lines.lastIndex) break
            val value = line.trimStart()
            val indent = line.length - value.length
            if (detailIndent != null && indent > detailIndent) continue
            detailIndent = null
            while (groups.isNotEmpty() && groups.last().first >= indent) groups.removeLast()
            val next = lines[i + 1]
            val deeper = next.length - next.trimStart().length > indent
            val match = (if (summary == null) tasty else spec).matchEntire(value)
            val pending = summary != null && deeper && next.trimStart().startsWith("# PENDING:")
            if (match == null && deeper && !pending) {
                if (groups.size >= 64) return emptyList()
                groups.add(indent to value)
                continue
            }
            if (match == null && summary == null) continue
            // Older Hspec specdoc prints successful examples without a marker.
            val marker = match?.groupValues?.get(2)
            val outcome = when {
                pending || marker in listOf("‐", "-", "SKIP", "PENDING") -> Outcome.PENDING
                marker in listOf("✘", "✗", "FAIL", "") -> Outcome.FAIL
                else -> Outcome.PASS
            }
            val position = if (outcome == Outcome.FAIL) {
                failed++
                if (summary == null) location(next)
                else locations[match?.groupValues?.get(3)?.toIntOrNull() ?: failed]
            } else null
            results.add(CabalResult(listOf(suite) + groups.map { it.second }, match?.groupValues?.get(1) ?: value, outcome, position))
            detailIndent = indent
        }
        if (results.size != total) return emptyList()
        if (summary != null && (failed != summary.groupValues[2].toIntOrNull() ||
                results.count { it.outcome == Outcome.PENDING } != (summary.groupValues[3].ifEmpty { "0" }.toIntOrNull()))
        ) return emptyList()
        return results
    }

    private fun location(line: String): String? {
        val value = line.trim()
        val text = lineOnly.matchEntire(value)?.let { it.groupValues[1] + ":1:" } ?: value
        return text.takeIf { GhcLocation.parse(it) != null }
    }
}
