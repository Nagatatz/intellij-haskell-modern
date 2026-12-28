package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.run.CabalCommand
import io.github.nagatatz.haskellmodern.run.CabalResults
import io.github.nagatatz.haskellmodern.run.Outcome
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class CabalResultsTest {
    private fun suite(body: String, name: String = "unit") =
        "Test suite $name: RUNNING...\n$body\nTest suite $name: FAIL\n"

    @Test fun sampleSuitesAndPositions() {
        val specs = suite("""
            numbers
              ok [✔]
              nested
                broken [✘]
                later [‐]
                  # PENDING: waiting
              again [✔]
            Failures:
              Spec.hs:5:30:
              1) numbers.nested broken
                   expected: 2
                    but got: 1
            Finished in 0.0004 seconds
            4 examples, 1 failure, 1 pending
        """.trimIndent(), "specs")
        val units = suite("""
            numbers
              ok:       OK
              nested
                broken: FAIL
                  Unit.hs:5:
                  expected: 2
                   but got: 1
              again:    OK
            1 out of 3 tests failed (0.00s)
        """.trimIndent())
        val tests = CabalResults.parse("building\n" + specs + units)
        assertEquals(listOf("ok", "broken", "later", "again", "ok", "broken", "again"), tests.map { it.name })
        assertEquals(listOf("PASS", "FAIL", "PENDING", "PASS", "PASS", "FAIL", "PASS"), tests.map { it.outcome.name })
        assertEquals(listOf("specs", "numbers", "nested"), tests[1].path)
        assertEquals(listOf("unit", "numbers"), tests.last().path)
        assertEquals(listOf("Spec.hs:5:30:", "Unit.hs:5:1:"), tests.mapNotNull { it.location })
        assertEquals(tests, CabalResults.parse((specs + units).replace("\n", "\r\n").replace("✔", "\u001b[32m✔\u001b[0m")))
        assertTrue(CabalResults.parse(specs.replace("4 examples", "3 examples")).isEmpty())
        assertTrue(CabalResults.parse(units.substringBefore("Test suite unit: FAIL")).isEmpty())
        assertTrue(CabalResults.parse(suite("noise\n  unexpected: OK")).isEmpty())
    }

    @Test fun olderSpecdocAndExplicitOptions() {
        val log = suite("group\n  ok\n  later\n    # PENDING: wait\n  bad FAILED [1]\nFailures:\n  A.hs:4:5:\n  1) group bad\nFinished in 1 second\n3 examples, 1 failure, 1 pending")
        val tests = CabalResults.parse(log)
        assertEquals(listOf(Outcome.PASS, Outcome.PENDING, Outcome.FAIL), tests.map { it.outcome })
        assertEquals("A.hs:4:5:", tests.last().location)
        for (args in listOf("--test-show-details=direct", "--test-show-details never", "--show-details=always")) {
            assertEquals(listOf("test") + args.split(" "), CabalCommand.TEST.arguments("", args))
        }
    }

    @Test fun namesAreNotSummaryMarkers() {
        val log = suite("numbers\n  parse: OK: FAIL\n    Unit.hs:5:\n    expected: 2\n1 out of 1 tests failed (0.00s)")
        val failure = CabalResults.parse(log).single()
        assertEquals("parse: OK", failure.name)
        assertEquals(Outcome.FAIL, failure.outcome)
        assertEquals("Unit.hs:5:1:", failure.location)
        assertTrue(CabalResults.parse(log.replace("1 out of 1 tests failed", "All 1 tests passed")).isEmpty())
        val tasty = suite("Finished in time\n  fast: OK\nAll 1 tests passed (0.00s)").replace(": FAIL", ": PASS")
        assertEquals(listOf("unit", "Finished in time"), CabalResults.parse(tasty).single().path)
        val hspec = suite("Failures:\n  works [✔]\nFinished in 0.1 seconds\n1 example, 0 failures").replace(": FAIL", ": PASS")
        assertEquals(listOf("unit", "Failures:"), CabalResults.parse(hspec).single().path)
    }

    @Test fun groupsEndingInResultMarkers() {
        for (hspec in listOf(true, false)) {
            val markers = if (hspec) listOf(" [✔]", " [✘]", " [‐]") else listOf(": OK", ": FAIL", ": PENDING")
            for (suffix in markers) for (depth in 1..3) {
                val groups = List(depth) { "parse-$it$suffix" }
                val output = buildString {
                    groups.forEachIndexed { i, label -> appendLine("  ".repeat(i) + label) }
                    appendLine("  ".repeat(depth) + "works" + markers.first())
                    append(if (hspec) "Finished in 0.1 seconds\n1 example, 0 failures" else "All 1 tests passed (0.00s)")
                }
                val tests = CabalResults.parse(suite(output).replace("Test suite unit: FAIL", "Test suite unit: PASS"))
                assertEquals(output, listOf("works"), tests.map { it.name })
                assertEquals(output, listOf("unit") + groups, tests.single().path)
                assertEquals(output, Outcome.PASS, tests.single().outcome)
            }
        }
    }

    @Test fun locatedFailureOwnsItsDetails() {
        for (name in listOf("numbers", "numbers: OK", "numbers: FAIL")) {
            for (detail in listOf("actual: OK", "inner: FAIL", "expected: SKIP", "log: PENDING")) {
                val log = suite("$name\n  broken: FAIL\n    Unit.hs:5:\n    $detail\n1 out of 1 tests failed (0.00s)")
                val tests = CabalResults.parse(log)
                assertEquals(log, listOf("broken"), tests.map { it.name })
                assertEquals(log, listOf("unit", name), tests.single().path)
                assertEquals(log, Outcome.FAIL, tests.single().outcome)
                assertEquals(log, "Unit.hs:5:1:", tests.single().location)
            }
        }
    }

    @Test fun positionPrefixDoesNotHideChildResult() {
        val outcomes = mapOf("FAIL" to Outcome.FAIL, "OK" to Outcome.PASS, "PENDING" to Outcome.PENDING)
        for ((marker, outcome) in outcomes) for (name in listOf("Unit.hs:5:1", "Unit.hs:(5,1)", "Unit.hs:5:1: child")) {
            val failed = outcome == Outcome.FAIL
            val details = if (failed) "\n    Unit.hs:8:\n    expected: 2\n     but got: 1" else ""
            val summary = if (failed) "1 out of 1 tests failed" else "All 1 tests passed"
            val log = suite("numbers: FAIL\n  $name: $marker$details\n$summary (0.00s)")
            val test = CabalResults.parse(log).single()
            assertEquals(log, listOf("unit", "numbers: FAIL"), test.path)
            assertEquals(log, name, test.name)
            assertEquals(log, outcome, test.outcome)
            assertEquals(log, if (failed) "Unit.hs:8:1:" else null, test.location)
        }
        for (position in listOf("Unit.hs:5:1:", "Unit.hs:(5,1):", "Unit.hs:5:1")) {
            val log = suite("broken: FAIL\n  $position\n  inner: FAIL\n1 out of 1 tests failed")
            val test = CabalResults.parse(log).single()
            assertEquals(log, "broken", test.name)
            assertEquals(log, position, test.location)
        }
    }

    @Test fun exhaustiveTwoGroups() {
        // Both outputs, every outcome pair and either a common parent or a sibling group.
        for (hspec in listOf(false, true)) for (same in listOf(false, true)) {
            for (first in Outcome.entries) for (second in Outcome.entries) {
                val outcomes = listOf(first, second)
                val failures = outcomes.count { it == Outcome.FAIL }
                val pending = outcomes.count { it == Outcome.PENDING }
                val lines = buildString {
                    appendLine("A")
                    outcomes.forEachIndexed { index, outcome ->
                        if (index == 1 && !same) appendLine("B")
                        val markers = if (hspec) listOf(" [✔]", " [✘]", " [‐]") else listOf(": OK", ": FAIL", ": SKIP")
                        appendLine("  test-$index" + markers[outcome.ordinal])
                    }
                    append(if (hspec) "2 examples, $failures failures, $pending pending" else "$failures out of 2 tests failed")
                }
                val tests = CabalResults.parse(suite(lines))
                assertEquals(lines, outcomes, tests.map { it.outcome })
                assertEquals(lines, listOf("unit", if (same) "A" else "B"), tests.last().path)
            }
        }
    }

    @Test fun randomTastyDepths() {
        val seed = 14128
        val random = Random(seed)
        repeat(250) {
            val groups = List(random.nextInt(1, 10)) { "group-${random.nextInt()}" }
            val name = "case: ${random.nextInt()}"
            val body = groups.mapIndexed { i, it -> "  ".repeat(i) + it }.joinToString("\n") +
                "\n" + "  ".repeat(groups.size) + "$name: OK (0.01s)\nAll 1 tests passed (0.01s)"
            val tests = CabalResults.parse(suite(body).replace(": FAIL", ": PASS"))
            assertEquals("seed=$seed body=$body", listOf(name), tests.map { it.name })
            assertEquals("seed=$seed body=$body", listOf("unit") + groups, tests.single().path)
        }
    }
}
