package io.github.nagatatz.haskellmodern.run

import com.intellij.util.execution.ParametersListUtil
import java.nio.file.Files
import java.nio.file.Path

internal enum class CabalCommand {
    BUILD, RUN, TEST, BENCH, REPL;

    override fun toString() = name.lowercase()

    fun arguments(target: String, extra: String): List<String> = buildList {
        add(this@CabalCommand.toString())
        if (target.isNotBlank()) {
            require(!target.trim().startsWith('-') && target.none { it == '\n' || it == '\r' }) {
                "Expected a Cabal component, not an option"
            }
            add(target.trim())
        }
        val args = ParametersListUtil.parse(extra)
        val options = args.takeWhile { it != "--" }
        if (this@CabalCommand == TEST && options.none {
                it.substringBefore('=') in listOf("--test-show-details", "--show-details")
            }) {
            add("--test-show-details=always")
        }
        addAll(args)
    }
}

internal object CabalProject {
    /** Resolve symlinks before walking. The IDE project is the search boundary. */
    fun find(base: Path, start: Path): Path? {
        val boundary = base.toRealPath()
        val directory = start.toRealPath()
        if (!directory.startsWith(boundary) || !Files.isDirectory(directory)) return null
        var nearestPackage: Path? = null
        var current = directory
        while (true) {
            if (Files.isRegularFile(current.resolve("cabal.project"))) return current
            if (nearestPackage == null && Files.newDirectoryStream(current, "*.cabal").use { entries ->
                    entries.any { Files.isRegularFile(it) }
                }) {
                nearestPackage = current
            }
            if (current == boundary) return nearestPackage
            current = current.parent
        }
    }
}

internal data class GhcLocation(val path: String, val line: Int, val column: Int, val range: IntRange) {
    /** GHC counts Unicode characters with eight-column tab stops. Documents use UTF-16 offsets. */
    fun sourceOffset(sourceLine: CharSequence): Int {
        var offset = 0
        var visual = 0
        while (offset < sourceLine.length && visual < column) {
            val ch = Character.codePointAt(sourceLine, offset)
            visual += if (ch == '\t'.code) 8 - visual % 8 else 1
            offset += Character.charCount(ch)
        }
        return offset
    }

    companion object {
        private val LOCATION = Regex(
            """^\s*(.+?\.(?:hs-boot|hsig|hsc|lhs|hs|cabal)):(?:(\d+):(\d+)|\((\d+),(\d+)\))(?=[:-]|\s|$)""",
        )

        fun parse(text: String): GhcLocation? {
            val match = LOCATION.find(text) ?: return null
            val (path, line, column, rangeLine, rangeColumn) = match.destructured
            val row = line.ifEmpty { rangeLine }.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val col = column.ifEmpty { rangeColumn }.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return GhcLocation(path, row - 1, col - 1, match.groups[1]!!.range.first..match.range.last)
        }
    }
}

internal enum class ReplInput {
    SELECTION, LOAD, TYPE, INFO;

    fun command(text: String): String? {
        if (text.isBlank() || '\u0000' in text || '\r' in text) return null
        if (this == SELECTION) {
            if (text.lineSequence().any { it.trimStart().startsWith(":}") }) return null
            return ":{\n$text\n:}\n"
        }
        if ('\n' in text) return null
        return when (this) {
            LOAD -> ":load \"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"\n"
            TYPE -> ":type " + text.trim() + "\n"
            INFO -> ":info " + text.trim() + "\n"
        }
    }
}
