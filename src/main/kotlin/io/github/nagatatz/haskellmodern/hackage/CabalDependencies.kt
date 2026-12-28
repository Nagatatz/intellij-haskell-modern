package io.github.nagatatz.haskellmodern.hackage

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project

/** Only edit unambiguous, space-indented components. Never rewrite existing constraints or comments. */
internal object CabalDependencies {
    private val stanza = Regex("""(?i)(?:library(?: +\S+)?|(?:executable|test-suite|benchmark|foreign-library|common) +\S+)""")
    private val field = Regex("""([A-Za-z][A-Za-z0-9-]*) *:""")
    private val packageName = Regex("""[A-Za-z0-9-]+""")

    private data class Line(val number: Int, val offset: Int, val indent: Int, val text: String)
    private data class Block(val first: Line, val lines: List<Line>) {
        val valueStart = field.find(first.text)!!.range.last + 1

        fun value() = lines.mapIndexed { i, line -> if (i == 0) line.text.drop(valueStart) else line.text }.joinToString(" ")
        fun contains(name: String) = value().split(',').any {
            packageName.find(it.trimStart())?.takeIf { match -> match.range.first == 0 }?.value.equals(name, ignoreCase = true)
        }
    }
    private data class Section(val header: Line, val indent: Int, val dependencies: List<Block>)
    private data class Insertion(val offset: Int, val text: String)

    private fun section(doc: Document, line: Int, editing: Boolean): Section? {
        fun read(i: Int): Line? {
            val start = doc.getLineStartOffset(i)
            val raw = doc.charsSequence.subSequence(start, doc.getLineEndOffset(i)).toString()
            val content = raw.trimStart(' ')
            val text = content.substringBefore("--").trimEnd()
            return if (text.isEmpty()) null else Line(i, start, raw.length - content.length, text)
        }
        // Whitespace and comments can separate stanzas. Never infer an edit target there.
        if (editing && read(line) == null) return null
        val header = (line downTo 0).asSequence().mapNotNull(::read).firstOrNull { it.indent == 0 } ?: return null
        if (!stanza.matches(header.text)) return null
        if (editing && header.text.startsWith("common ", ignoreCase = true)) return null
        val lines = (header.number + 1 until doc.lineCount).asSequence().mapNotNull(::read)
            .takeWhile { it.indent > 0 }.toList()
        // Explicit blocks can put an apparent section at column zero. Imports can introduce hidden dependencies.
        if (doc.charsSequence.any { it == '{' || it == '}' || it == '\t' }) return null
        val indent = lines.minOfOrNull { it.indent } ?: 2
        val dependencies = mutableListOf<Block>()
        var i = 0
        while (i < lines.size) {
            val start = i++
            val first = lines[start]
            // A field owns its entire continuation, even prose resembling a dependency.
            // Conditionals are not fields, so their child fields are still inspected.
            val key = field.matchAt(first.text, 0)?.groupValues?.get(1)?.lowercase() ?: continue
            if (editing && key == "import") return null
            while (i < lines.size && lines[i].indent > first.indent) i++
            if (key == "build-depends") dependencies.add(Block(first, lines.subList(start, i)))
        }
        return Section(header, indent, dependencies)
    }

    private fun addition(doc: Document, line: Int, pkg: PackageVersion): Insertion? {
        val section = section(doc, line, editing = true) ?: return null
        if (section.dependencies.any { it.contains(pkg.name) }) return null
        val fields = section.dependencies.filter { it.first.indent == section.indent }
        if (fields.size > 1) return null
        val dep = pkg.dependency
        val block = fields.singleOrNull() ?: return Insertion(
            doc.getLineEndOffset(section.header.number), "\n" + " ".repeat(section.indent) + "build-depends: $dep",
        )
        val first = block.first
        val rest = first.text.drop(block.valueStart)
        val head = first.offset + first.indent + block.valueStart
        if (rest.isNotBlank()) {
            val start = head + rest.length - rest.trimStart().length
            return Insertion(start, if (rest.trimStart().startsWith(',')) ", $dep " else "$dep, ")
        }
        val next = block.lines.getOrNull(1) ?: return Insertion(head, " $dep")
        val item = if (next.text.startsWith(',')) ", $dep" else "$dep,"
        return Insertion(next.offset, " ".repeat(next.indent) + item + "\n")
    }

    fun add(project: Project, doc: Document, line: Int, pkg: PackageVersion): Boolean {
        val edit = addition(doc, line, pkg) ?: return false
        WriteCommandAction.runWriteCommandAction(project, "Add ${pkg.name} dependency", null, Runnable {
            doc.insertString(edit.offset, edit.text)
        })
        return true
    }

    fun prefix(doc: Document, offset: Int): String? {
        val line = doc.getLineNumber(offset)
        val before = doc.charsSequence.subSequence(doc.getLineStartOffset(line), offset).toString()
        if ("--" in before || doc.charsSequence.subSequence(offset, doc.getLineEndOffset(line)).isNotBlank()) return null
        val prefix = before.takeLastWhile { it.isLetterOrDigit() || it == '-' }
        if (prefix.isEmpty()) return null
        val fields = section(doc, line, editing = false)?.dependencies ?: return null
        val block = fields.singleOrNull { it.lines.any { row -> row.number == line } } ?: return null
        val start = block.first.offset + block.first.indent + block.valueStart
        if (offset - prefix.length < start) return null
        val previous = doc.charsSequence.subSequence(start, offset - prefix.length).lineSequence()
            .joinToString(" ") { it.substringBefore("--") }.trim()
        return prefix.takeIf { previous.isEmpty() || previous.endsWith(',') }
    }
}
