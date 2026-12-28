package io.github.nagatatz.haskellmodern.hackage

import com.intellij.openapi.components.Service
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.IOException
import java.io.InputStream

internal data class PackageVersion(val name: String, val version: List<Int>) {
    val number get() = version.joinToString(".")
    val dependency get() = "$name >= $number && < ${version.first()}.${version.getOrElse(1) { 0 }.toLong() + 1}"
}

internal class HackageIndex private constructor(private val packages: List<PackageVersion>) {
    val size get() = packages.size

    fun search(prefix: String, limit: Int = 100): List<PackageVersion> =
        packages.asSequence().filter { it.name.startsWith(prefix, ignoreCase = true) }.take(limit).toList()

    companion object {
        val EMPTY = HackageIndex(emptyList())
        private val component = Regex("[a-zA-Z0-9]+")
        private val digits = Regex("[0-9]+")

        /** No extraction or network access. Ignore revisions, metadata and non-package entries. */
        fun read(input: InputStream, checkCancelled: () -> Unit = {}): HackageIndex {
            val latest = mutableMapOf<String, PackageVersion>()
            TarArchiveInputStream(input.buffered()).use { tar ->
                while (true) {
                    checkCancelled()
                    val entry = tar.nextEntry ?: break
                    if (!entry.isFile || entry.isLink || entry.isSymbolicLink) continue
                    val path = entry.name.removePrefix("./").split('/')
                    if (path.size != 3 || path[2] != "${path[0]}.cabal") continue
                    val name = path[0]
                    if (name.length > 200 || name.split('-').any { !component.matches(it) || digits.matches(it) }) continue
                    if (path[1].length > 100) continue
                    val parts = path[1].split('.')
                    if (parts.any { !digits.matches(it) || it.toIntOrNull() == null }) continue
                    val version = parts.map { it.toInt() }
                    val previous = latest[name]
                    if (previous == null || newer(version, previous.version)) {
                        latest[name] = PackageVersion(name, version)
                    }
                }
            }
            if (latest.isEmpty()) throw IOException("No Cabal packages in this index")
            return HackageIndex(latest.values.sortedBy { it.name.lowercase() })
        }

        private fun newer(a: List<Int>, b: List<Int>): Boolean {
            for (i in 0 until minOf(a.size, b.size)) {
                if (a[i] != b[i]) return a[i] > b[i]
            }
            return a.size > b.size
        }
    }
}

@Service(Service.Level.PROJECT)
internal class HackageCatalog {
    @Volatile var index = HackageIndex.EMPTY
}
