package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.lsp.MarkdownHtml
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownLinksTest {
    @Test
    fun keepsWebLinksAndEscapesQueries() {
        assertEquals(
            """<a href="https://example.org/?a=1&amp;b=2"><code>&lt;$&gt;</code></a>""",
            MarkdownHtml.inline("[`<$>`](https://example.org/?a=1&b=2)"),
        )
    }

    @Test
    fun rendersOtherTargetsAsText() {
        for (url in listOf("file:///tmp/source", "javascript:void", "data:text/html,x", "http:/bad", "//host")) {
            assertEquals("&lt;doc&gt;", MarkdownHtml.inline("[<doc>]($url)"))
        }
    }

    @Test
    fun controlCharactersCannotReferenceInternalPlaceholders() {
        assertEquals("�99� �2�", MarkdownHtml.inline("\u000099\u0000 \u00012\u0001"))
    }
}
