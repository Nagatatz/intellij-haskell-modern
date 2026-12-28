package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.hackage.HackageIndex
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

internal fun indexOfPackages(vararg paths: String): HackageIndex {
    val bytes = ByteArrayOutputStream()
    TarArchiveOutputStream(bytes).use { tar ->
        for (path in paths) {
            val entry = TarArchiveEntry(path)
            entry.size = 3
            tar.putArchiveEntry(entry)
            tar.write(byteArrayOf(65, 66, 67))
            tar.closeArchiveEntry()
        }
    }
    return HackageIndex.read(bytes.toByteArray().inputStream())
}

class HackageIndexTest {
    @Test fun offlineRevisionsAndRanges() {
        assertTrue(HackageIndex.EMPTY.search("a").isEmpty())
        val index = indexOfPackages(
            "aeson/2.10.1/aeson.cabal", "aeson/2.9/aeson.cabal", "aeson/2.10.1/aeson.cabal",
            "aeson-pretty/0.8/aeson-pretty.cabal", "aeson-pretty/0.8.1/aeson-pretty.cabal",
            "aeson/2.11.0/package.json", "bad/1/different.cabal", "12/1/12.cabal", "base/4/base.cabal",
            "bad/99999999999999/bad.cabal", "foo/0.0-pre/foo.cabal", "aeson/99/../../aeson.cabal",
        )
        assertEquals(3, index.size)
        assertEquals(listOf("aeson >= 2.10.1 && < 2.11", "aeson-pretty >= 0.8.1 && < 0.9"),
            index.search("AES").map { it.dependency })
        assertEquals("base >= 4 && < 4.1", index.search("base").single().dependency)
        assertTrue(index.search("son").isEmpty())
        assertThrows(IOException::class.java) { indexOfPackages("foo/1/package.json") }
    }

    @Test fun allVersionSubsets() {
        // Finite model with a preordered oracle, all subsets in both archive orders.
        val versions = listOf("0.9", "0.10", "1", "1.0", "1.0.1", "1.1")
        for (mask in 1 until (1 shl versions.size)) {
            val subset = versions.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            for (items in listOf(subset, subset.asReversed())) {
                val index = indexOfPackages(*items.map { "lib/$it/lib.cabal" }.toTypedArray())
                assertEquals("mask=$mask order=$items", subset.last(), index.search("li").single().number)
            }
        }
    }

    @Test fun randomPrefixSearch() {
        val seed = 15128
        val random = Random(seed)
        val names = List(200) { "pkg${random.nextInt(2000)}-x" }.distinct().sorted()
        val index = indexOfPackages(*names.shuffled(random).map { "$it/1.0/$it.cabal" }.toTypedArray())
        repeat(250) {
            val prefix = names.random(random).take(random.nextInt(9))
            val limit = random.nextInt(1, 150)
            assertEquals("seed=$seed prefix=$prefix limit=$limit", names.filter { it.startsWith(prefix) }.take(limit),
                index.search(prefix, limit).map { it.name })
        }
    }
}
