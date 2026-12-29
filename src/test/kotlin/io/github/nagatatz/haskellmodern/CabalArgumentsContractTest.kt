package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.run.CabalCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random

class CabalArgumentsContractTest {
    private enum class Details { UNDECIDED, DEFAULT, EXPLICIT }

    @Test fun firstDecisiveArgumentControlsTheDefault() {
        // Each symbol carries its transition out of UNDECIDED. Both decisions are final.
        val symbols = mapOf(
            listOf("--") to Details.DEFAULT,
            listOf("--test-show-details=direct") to Details.EXPLICIT,
            listOf("--show-details", "never") to Details.EXPLICIT,
            listOf("--show-details-extra=always") to Details.UNDECIDED,
            listOf("--test-options=--test-show-details=never") to Details.UNDECIDED,
        )
        var words = 0
        fun visit(args: List<String>, state: Details, remaining: Int) {
            words++
            val extra = args.joinToString(" ")
            for (command in CabalCommand.entries) {
                val prefix = listOf(command.name.lowercase(), "test:unit")
                val defaults = if (command == CabalCommand.TEST && state != Details.EXPLICIT) {
                    listOf("--test-show-details=always")
                } else emptyList()
                assertEquals("command=$command state=$state extra=$extra", prefix + defaults + args,
                    command.arguments("  test:unit  ", extra))
            }
            if (remaining == 0) return
            for ((tokens, decision) in symbols) {
                visit(args + tokens, if (state == Details.UNDECIDED) decision else state, remaining - 1)
            }
        }
        visit(emptyList(), Details.UNDECIDED, 4)
        assertEquals(781, words)
    }

    @Test fun appendingProgramArgumentsCannotChangeCabalOptions() {
        val seed = 33001
        val random = Random(seed)
        repeat(256) { index ->
            val target = if (random.nextBoolean()) "test:unit-$index" else ""
            val prefix = listOf("--enable-tests", "--show-details=never", "--test-show-details direct")
                .random(random)
            val tail = listOf("--show-details=always", "--", "--test-show-details", "λ $index",
                "C:\\work tree\\pkg-${random.nextInt(1000)}").shuffled(random)
            val extra = "$prefix -- " + tail.joinToString(" ") { "\"$it\"" }
            val before = CabalCommand.TEST.arguments(target, prefix)
            assertEquals("seed=$seed index=$index target=$target extra=$extra", before + "--" + tail,
                CabalCommand.TEST.arguments(target, extra))
        }
    }

    @Test fun componentBoundaryRejectsLineBreaksBeforeTrimming() {
        for (command in CabalCommand.entries) {
            val empty = command.arguments("", "")
            assertEquals(empty, command.arguments(" \t ", ""))
            assertEquals(listOf(empty.first(), "unit-x") + empty.drop(1), command.arguments(" unit-x\t", ""))
            for (invalid in listOf("  -x", "\nunit", "unit\r", "un\nit", "un\rit")) {
                val input = invalid.replace("\n", "\\n").replace("\r", "\\r")
                assertThrows("command=$command target=$input", IllegalArgumentException::class.java) {
                    command.arguments(invalid, "")
                }
            }
        }
    }
}
