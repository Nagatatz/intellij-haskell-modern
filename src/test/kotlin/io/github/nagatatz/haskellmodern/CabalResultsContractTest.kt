package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.run.CabalResult
import io.github.nagatatz.haskellmodern.run.CabalResults
import io.github.nagatatz.haskellmodern.run.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class CabalResultsContractTest {
    private fun suite(name: String, body: String, status: String = "PASS") =
        "Test suite $name: RUNNING...\n$body\nTest suite $name: $status\n"

    @Test fun bothReportersRecoverTheOriginalCasesAndLocations() {
        val seed = 33002
        val random = Random(seed)
        repeat(128) { index ->
            val outcomes = (listOf(Outcome.FAIL, Outcome.PENDING, Outcome.FAIL, Outcome.PASS) +
                List(random.nextInt(8)) { Outcome.entries.random(random) }).shuffled(random)
            val width = random.nextInt(1, 4)
            val cases = outcomes.mapIndexed { i, outcome ->
                val location = if (outcome == Outcome.FAIL) "src space/Spec$i.hs:${random.nextInt(1, 500)}:3:" else null
                CabalResult(listOf("suite-$index", "group-${i / width}"), "case λ$i", outcome, location)
            }
            val failures = cases.filter { it.outcome == Outcome.FAIL }
            val trace = "seed=$seed index=$index cases=$cases"
            val spec = hspec(cases, failures)
            val units = tasty(cases)
            assertEquals("$trace\n$spec", cases, CabalResults.parse(spec))
            assertEquals("$trace\n$units", cases, CabalResults.parse(units))

            // Renumber the references and corresponding details together, keeping leaf order.
            val renumbered = hspec(cases, failures.reversed())
            assertEquals("$trace\n$renumbered", cases, CabalResults.parse(renumbered))
            val partial = units.substringBeforeLast("Test suite ").replaceFirst("suite-$index", "cut-$index")
            val interrupted = partial + spec
            assertEquals("$trace\n$interrupted", cases, CabalResults.parse(interrupted))
        }
    }

    private fun hspec(cases: List<CabalResult>, failures: List<CabalResult>): String {
        val body = buildString {
            for ((group, tests) in cases.groupBy { it.path.last() }) {
                appendLine(group)
                for (test in tests) {
                    val marker = when (test.outcome) {
                        Outcome.PASS -> "[✔]"
                        Outcome.FAIL -> "FAILED [${failures.indexOf(test) + 1}]"
                        Outcome.PENDING -> "[-]"
                    }
                    appendLine("  ${test.name} $marker")
                }
            }
            appendLine("Failures:")
            failures.forEachIndexed { i, test ->
                appendLine("  ${test.location}")
                appendLine("  ${i + 1}) ${test.path.last()} ${test.name}")
            }
            val pending = cases.count { it.outcome == Outcome.PENDING }
            append("${cases.size} examples, ${failures.size} failures, $pending pending")
        }
        return suite(cases.first().path.first(), body, "FAIL")
    }

    private fun tasty(cases: List<CabalResult>): String {
        val body = buildString {
            for ((group, tests) in cases.groupBy { it.path.last() }) {
                appendLine(group)
                for (test in tests) {
                    val marker = when (test.outcome) {
                        Outcome.PASS -> "OK"
                        Outcome.FAIL -> "FAIL"
                        Outcome.PENDING -> "SKIP"
                    }
                    appendLine("  ${test.name}: $marker")
                    if (test.location != null) appendLine("    ${test.location}")
                }
            }
            val failures = cases.count { it.outcome == Outcome.FAIL }
            append("$failures out of ${cases.size} tests failed")
        }
        return suite(cases.first().path.first(), body, "FAIL")
    }

    @Test fun onlyAMatchingTrailerCommitsASuite() {
        val body = "one: OK\nAll 1 tests passed"
        val partial = suite("middle", body).replace("middle: PASS", "other: PASS")
        val log = suite("first", body) + partial + suite("last", body)
        val expected = listOf("first", "last").map { CabalResult(listOf(it), "one", Outcome.PASS) }
        assertEquals(log, expected, CabalResults.parse(log))
    }

    @Test fun limitsDiscardOnlyTheOversizedSuite() {
        val summary = "All 1 tests passed"
        val before = suite("before", "a: OK\n$summary")
        val after = suite("after", "b: OK\n$summary")
        fun checkMiddle(trace: String, body: String, expected: CabalResult?) {
            val results = listOfNotNull(
                CabalResult(listOf("before"), "a", Outcome.PASS),
                expected,
                CabalResult(listOf("after"), "b", Outcome.PASS),
            )
            assertEquals(trace, results, CabalResults.parse(before + suite("middle", body) + after))
        }

        val leaf = CabalResult(listOf("middle"), "leaf", Outcome.PASS)
        for (delta in -1..1) {
            val length = 8192 + delta
            val name = "𐐀" + "x".repeat(length - "𐐀: OK".length)
            checkMiddle("UTF-16 length=$length", "$name: OK\n$summary", leaf.copy(name = name).takeIf { delta <= 0 })

            val count = 50000 + delta
            val body = "note\n".repeat(count - 2) + "leaf: OK\n$summary"
            checkMiddle("body lines=$count", body, leaf.takeIf { delta <= 0 })

            val depth = 64 + delta
            val groups = List(depth) { "group-$it" }
            val nested = buildString {
                groups.forEachIndexed { i, group -> appendLine(" ".repeat(i) + group) }
                append(" ".repeat(depth) + "leaf: OK\n$summary")
            }
            checkMiddle("depth=$depth", nested, leaf.copy(path = leaf.path + groups).takeIf { delta <= 0 })
        }
    }
}
