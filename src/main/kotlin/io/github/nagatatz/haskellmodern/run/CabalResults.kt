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
    private val tastySummary = Regex("""(?:All |(\d+) out of )(\d+) tests? (passed|failed)(?: \(.*\))?""")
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
        val units = tastySummary.matchEntire(last)
        val total = (summary?.groupValues?.get(1) ?: units?.groupValues?.get(2))?.toIntOrNull() ?: return emptyList()
        val expectedFailures = when {
            summary != null -> summary.groupValues[2].toIntOrNull()
            units == null -> null
            units.groupValues[1].isEmpty() && units.groupValues[3] == "passed" -> 0
            units.groupValues[3] == "failed" -> units.groupValues[1].toIntOrNull()
            else -> null
        } ?: return emptyList()
        val failures = if (summary != null && expectedFailures > 0) lines.lastIndexOf("Failures:") else -1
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
            if (i == failures || i == lines.lastIndex) break
            if (summary != null && i == lines.lastIndex - 1 && line.startsWith("Finished in ")) break
            val value = line.trimStart()
            val indent = line.length - value.length
            if (detailIndent != null && indent > detailIndent) continue
            detailIndent = null
            while (groups.isNotEmpty() && groups.last().first >= indent) groups.removeLast()
            val next = lines[i + 1]
            val deeper = next.length - next.trimStart().length > indent
            val match = (if (summary == null) tasty else spec).matchEntire(value)
            val pending = summary != null && deeper && next.trimStart().startsWith("# PENDING:")
            // A group label may itself end in a status. Look for a child result before treating
            // the indented block as diagnostics (tasty) or a pending reason (Hspec).
            // In tasty-hunit the source position introduces an opaque failure message.
            // A test name can also start with a position, e.g. "Unit.hs:5:1: FAIL".
            val failurePosition = if (summary == null && deeper && match?.groupValues?.get(2) == "FAIL") {
                location(next, standalone = true)
            } else null
            val group = deeper && !pending && failurePosition == null && (match == null || summary != null ||
                lines.subList(i + 1, lines.size).asSequence().takeWhile { it.length - it.trimStart().length > indent }
                    .any { tasty.matches(it.trimStart()) })
            if (group) {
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
                if (summary == null) failurePosition
                else locations[match?.groupValues?.get(3)?.toIntOrNull() ?: failed]
            } else null
            results.add(CabalResult(listOf(suite) + groups.map { it.second }, match?.groupValues?.get(1) ?: value, outcome, position))
            detailIndent = indent
        }
        if (results.size != total) return emptyList()
        if (failed != expectedFailures) return emptyList()
        if (summary != null) {
            val pending = summary.groupValues[3].ifEmpty { "0" }.toIntOrNull()
            if (results.count { it.outcome == Outcome.PENDING } != pending) return emptyList()
        }
        return results
    }

    private fun location(line: String, standalone: Boolean = false): String? {
        val value = line.trim()
        val text = lineOnly.matchEntire(value)?.let { it.groupValues[1] + ":1:" } ?: value
        val parsed = GhcLocation.parse(text) ?: return null
        return text.takeIf { !standalone || parsed.range.last == text.removeSuffix(":").lastIndex }
    }
}
