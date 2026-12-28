package io.github.nagatatz.haskellmodern.editor

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import io.github.nagatatz.haskellmodern.hackage.CabalDependencies
import io.github.nagatatz.haskellmodern.hackage.HackageCatalog
import com.intellij.openapi.project.DumbAware
import io.github.nagatatz.haskellmodern.cabal.CabalFileType
import io.github.nagatatz.haskellmodern.cabal.CabalLexer
import io.github.nagatatz.haskellmodern.lang.HaskellFileType
import io.github.nagatatz.haskellmodern.lang.HaskellTokenTypes

internal object Suggestions {
    private val projectFields = listOf(
        "packages", "optional-packages", "constraints", "allow-newer", "index-state", "with-compiler",
        "tests", "benchmarks", "write-ghc-environment-files", "optimization", "active-repositories",
    )
    private val packageFields = listOf(
        "cabal-version", "name", "version", "license", "license-file", "author", "maintainer",
        "synopsis", "description", "category", "build-type", "extra-source-files", "data-files", "homepage",
    )
    private val componentFields = listOf(
        "import", "hs-source-dirs", "build-depends", "build-tool-depends",
        "other-modules", "default-language", "default-extensions", "other-extensions",
        "ghc-options", "cpp-options", "buildable", "autogen-modules", "extra-libraries",
    )
    private val extensions = listOf(
        "BangPatterns", "BlockArguments", "DataKinds", "DeriveAnyClass", "DeriveGeneric", "DerivingStrategies",
        "FlexibleContexts", "FlexibleInstances", "FunctionalDependencies", "GADTs", "GeneralizedNewtypeDeriving",
        "ImportQualifiedPost", "LambdaCase", "MultiParamTypeClasses", "NamedFieldPuns", "NoImplicitPrelude",
        "OverloadedLabels", "OverloadedRecordDot", "OverloadedStrings", "PatternSynonyms", "QuasiQuotes",
        "RankNTypes", "RecordWildCards", "ScopedTypeVariables", "StrictData", "TemplateHaskell",
        "TupleSections", "TypeApplications", "TypeFamilies", "TypeOperators", "ViewPatterns",
    )
    private val options = listOf(
        "-Wall", "-Wcompat", "-Werror", "-Wextra", "-Wincomplete-uni-patterns", "-Wincomplete-record-updates",
        "-Wmissing-signatures", "-Wunused-imports", "-Wno-unused-imports", "-Wno-orphans", "-O0", "-O1",
        "-O2", "-threaded", "-rtsopts", "-fno-warn-orphans", "-fdefer-typed-holes", "-fno-code",
    )
    private val field = Regex("""(?:[a-zA-Z][a-zA-Z-]*)?""")
    private val pragma = Regex("""\{-#\s*(LANGUAGE|OPTIONS_GHC)\s+([^#}]*)""")

    data class Choices(val prefix: String, val items: List<String>)

    fun cabal(name: String, line: String, following: String, section: String = ""): Choices? {
        val prefix = line.trimStart()
        if (!field.matches(prefix) || following.isNotBlank()) return null
        val fields = if (name == "cabal.project" || name == "cabal.project.local") {
            when (section) {
                "" -> projectFields
                "source-repository-package" -> listOf("type", "location", "tag", "branch", "subdir")
                "package" -> listOf("flags", "tests", "benchmarks", "optimization", "ghc-options")
                "repository" -> listOf("url", "secure", "root-keys", "key-threshold")
                else -> return null
            }
        } else {
            if (!name.endsWith(".cabal")) return null
            when (section) {
                "" -> packageFields
                "library" -> componentFields + listOf("exposed-modules", "exposed", "visibility")
                "executable" -> componentFields + "main-is"
                "test-suite", "benchmark" -> componentFields + listOf("main-is", "type")
                "foreign-library" -> componentFields + listOf("type", "options")
                "common" -> componentFields
                "flag" -> listOf("description", "default", "manual")
                "source-repository" -> listOf("type", "location", "module", "branch", "tag", "subdir")
                "custom-setup" -> listOf("setup-depends")
                else -> return null
            }
        }
        return Choices(prefix, fields.map { "$it: " })
    }

    private val header = Regex("""[a-zA-Z][a-zA-Z0-9_-]*[ \t]*:""")

    // An explicit stanza may have no indentation, or put its opening brace on a separate line.
    private fun insideExplicitSection(doc: Document, line: Int): Boolean {
        val previous = doc.charsSequence.subSequence(0, doc.getLineStartOffset(line))
        if ('{' !in previous) return false
        var depth = 0
        var fieldIndent = -1
        for (raw in previous.lineSequence()) {
            val content = raw.trimStart()
            if (content.isEmpty() || content.startsWith("--")) continue
            val indent = raw.length - content.length
            // Field continuations are opaque even when the prose looks like a stanza or an option ends in }.
            if (fieldIndent >= 0 && indent > fieldIndent) continue
            fieldIndent = if (header.matchesAt(content, 0)) indent else -1
            if (fieldIndent >= 0) continue
            val text = content.substringBefore("--")
            if ('{' !in text && '}' !in text) continue
            val word = text.takeWhile { it.isLetterOrDigit() || it == '-' }.lowercase()
            if (!text.startsWith('{') && !text.startsWith('}') &&
                word !in CabalLexer.SECTIONS && word !in CabalLexer.CONDITIONALS) continue
            for (c in text) {
                if (c == '{') depth++
                if (c == '}' && depth > 0) depth--
            }
        }
        return depth > 0
    }

    /** Empty for top-level fields, null for values or unsupported nesting. Only follow indentation ancestors. */
    fun enclosingSection(doc: Document, line: Int, indent: Int): String? {
        if (insideExplicitSection(doc, line)) return null
        if (indent == 0) return ""
        var depth = indent
        for (i in line - 1 downTo 0) {
            val raw = doc.charsSequence.subSequence(doc.getLineStartOffset(i), doc.getLineEndOffset(i))
            val content = raw.trimStart()
            if (content.isEmpty() || content.startsWith("--")) continue
            val level = raw.length - content.length
            if (level >= depth) continue
            if (header.matchesAt(content, 0)) return null
            val word = content.takeWhile { !it.isWhitespace() }.toString().lowercase()
            if (level == 0) return word
            if (word !in CabalLexer.CONDITIONALS) return null
            depth = level
        }
        return null
    }

    fun pragma(beforeCaret: String): Choices? {
        val (kind, body) = pragma.matchEntire(beforeCaret)?.destructured ?: return null
        val prefix = body.takeLastWhile { it.isLetterOrDigit() || it == '-' }
        if (prefix.length < body.length && body[body.lastIndex - prefix.length].let { it != ',' && !it.isWhitespace() }) {
            return null
        }
        return Choices(prefix, if (kind == "LANGUAGE") extensions else options)
    }
}

class HaskellCompletions : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val file = parameters.originalFile
        val offset = parameters.offset
        val doc = parameters.editor.document
        val text = doc.charsSequence
        val choices = when (file.fileType) {
            CabalFileType -> {
                val index = file.project.service<HackageCatalog>().index
                if (file.name.endsWith(".cabal") && index.size > 0) {
                    val prefix = CabalDependencies.prefix(doc, offset)
                    if (prefix != null) {
                        val packages = result.withPrefixMatcher(prefix)
                        for (pkg in index.search(prefix)) {
                            packages.addElement(LookupElementBuilder.create(pkg.name).withTypeText(pkg.number))
                        }
                        return
                    }
                }
                val line = doc.getLineNumber(offset)
                val before = text.subSequence(doc.getLineStartOffset(line), offset).toString()
                val section = Suggestions.enclosingSection(doc, line, before.length - before.trimStart().length) ?: return
                Suggestions.cabal(
                    file.name, before,
                    text.subSequence(offset, doc.getLineEndOffset(line)).toString(), section,
                )
            }
            HaskellFileType -> {
                if (offset == 0) return
                val token = file.findElementAt(offset - 1) ?: return
                if (token.node.elementType != HaskellTokenTypes.PRAGMA) return
                Suggestions.pragma(text.subSequence(token.textRange.startOffset, offset).toString())
            }
            else -> null
        } ?: return
        val target = result.withPrefixMatcher(choices.prefix)
        for (value in choices.items) {
            if (value.startsWith(choices.prefix, ignoreCase = true)) {
                val item = LookupElementBuilder.create(value).withPresentableText(value.trimEnd())
                if (file.fileType == HaskellFileType) {
                    target.addElement(item.withInsertHandler { context, _ ->
                        // Enter replaces the prefix only. Consume the rest of this name or hyphenated option.
                        val start = context.tailOffset
                        val current = context.document.charsSequence
                        var end = start
                        while (end < current.length && (current[end].isLetterOrDigit() || current[end] == '-')) end++
                        if (end > start) context.document.deleteString(start, end)
                    })
                } else {
                    target.addElement(item)
                }
            }
        }
    }
}

class HaskellTemplateContext : TemplateContextType("Haskell") {
    override fun isInContext(context: TemplateActionContext): Boolean {
        val file = context.file
        if (file.fileType != HaskellFileType) return false
        val type = file.findElementAt(context.startOffset)?.node?.elementType ?: return true
        return type !in HaskellTokenTypes.COMMENTS && type !in HaskellTokenTypes.STRINGS &&
            type != HaskellTokenTypes.PRAGMA
    }
}
