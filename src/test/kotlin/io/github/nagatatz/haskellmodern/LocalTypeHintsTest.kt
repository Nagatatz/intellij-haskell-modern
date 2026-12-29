package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.lsp.LocalBinding
import io.github.nagatatz.haskellmodern.lsp.localBindings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class LocalTypeHintsTest {
    private fun hover(signature: String) = "```haskell\n$signature\n```\n\n*Defined at Main.hs:2:3*"

    @Test
    fun boundedBindingGrammar() {
        // One candidate per fragment. Only the first head, first two names and first operator
        // form a simple local binding. Whitespace and comments leave that decision unchanged.
        val heads = listOf("let", "let'", "where", "-- let fake = 0\n", "\"let\"")
        val names = listOf("x", "λ'", "_", "Just", "in", "M.x")
        val operators = listOf("=", "==", "::", "<-", "x =")
        val gaps = listOf(" ", "\n  ", " {- {- let y = -} -} ", " -- let z = 2\n  ")
        for ((h, head) in heads.withIndex()) for ((n, name) in names.withIndex()) {
            for ((o, operator) in operators.withIndex()) for (before in gaps) for (after in gaps) {
                val prefix = "f = $head$before"
                val source = "$prefix$name$after$operator 1"
                val expected = if (h == 0 && n < 2 && o == 0) listOf(LocalBinding(name, prefix.length)) else emptyList()
                assertEquals(source, expected, localBindings(source))
            }
        }
    }

    @Test
    fun onlyUseTheMatchingHoverType() {
        val binding = LocalBinding("x", 4)
        assertEquals(":: Int", binding.hint(hover("x :: Int")))
        assertEquals(":: a -> a", binding.hint(hover("x::a -> a")))
        assertNull(binding.hint(hover("xx :: Int")))
        assertNull(binding.hint(hover("y :: Int") + "\n" + hover("x :: Bool")))
        assertNull(binding.hint(hover("x :: ")))
        assertNull(binding.hint(hover("x")))
        assertNull(binding.hint(hover("x :: a\n  -> a")))
        assertNull(binding.hint("x :: Int"))
    }

    @Test
    fun generatedBindingsUseUtf16OffsetsAndIgnoreDecoys() {
        val seed = 142912
        val random = Random(seed)
        repeat(500) { trial ->
            val expected = mutableListOf<LocalBinding>()
            val source = buildString {
                repeat(random.nextInt(1, 12)) {
                    val name = listOf("café", "_tmp", "answer'", "val2", "β").random(random)
                    append("f$it = \"🐑 let $name = ()\" ++ ")
                    if (random.nextBoolean()) {
                        append("let\t")
                        expected.add(LocalBinding(name, length))
                        append("$name = \"ok\" in $name")
                    } else {
                        append("let $name :: String\n    $name = \"\" in $name")
                    }
                    append(" -- let $name = ()\n")
                }
            }
            val message = "seed=$seed trial=$trial\n$source"
            val actual = localBindings(source)
            assertEquals(message, expected, actual)
            for (binding in actual) {
                assertEquals(message, binding.name, source.substring(binding.offset, binding.end))
                val type = listOf("Int", "[Char]", "Maybe Bool", "a -> a").random(random)
                assertEquals(message, ":: $type", binding.hint(hover("${binding.name} :: $type")))
                assertNull(message, binding.hint(hover("${binding.name}x :: $type")))
            }
        }
    }

    @Test
    fun hoverRequestBudget() {
        val source = (0..40).joinToString("\n") { "f$it = let n$it = True in n$it" }
        assertEquals((0..31).map { "n$it" }, localBindings(source).map { it.name })
    }
}
