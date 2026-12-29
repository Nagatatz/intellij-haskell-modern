package io.github.nagatatz.haskellmodern.lsp

import io.github.nagatatz.haskellmodern.lang.HaskellLexer
import io.github.nagatatz.haskellmodern.lang.HaskellTokenTypes as T

/** Only ask HLS about simple local bindings. Top-level signatures already have code lenses. */
internal data class LocalBinding(val name: String, val offset: Int) {
    val end: Int get() = offset + name.length

    fun hint(markdown: String): String? {
        val signature = HoverInfo.parse(markdown).signatures.firstOrNull() ?: return null
        if (signature.substringBefore("::").trim() != name) return null
        val type = signature.substringAfter("::", "").trim()
        if (type.isEmpty() || '\n' in type) return null
        return ":: $type"
    }
}

internal fun localBindings(source: CharSequence): List<LocalBinding> = buildList {
    val lexer = HaskellLexer()
    lexer.start(source)
    var afterLet = false
    var binding: LocalBinding? = null
    // Keep a single edit from issuing unbounded hover requests.
    while (lexer.tokenType != null && size < 32) {
        val token = lexer.tokenType
        if (token != T.WHITE_SPACE && !T.COMMENTS.contains(token)) {
            if (binding != null && token == T.RESERVED_OP && lexer.tokenText == "=") add(binding)
            binding = if (afterLet && token == T.VARID && lexer.tokenText != "_") {
                LocalBinding(lexer.tokenText, lexer.tokenStart)
            } else null
            afterLet = token == T.KEYWORD && lexer.tokenText == "let"
        }
        lexer.advance()
    }
}
