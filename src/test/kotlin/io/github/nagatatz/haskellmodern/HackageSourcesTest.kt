package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.hackage.PackageVersion
import io.github.nagatatz.haskellmodern.hackage.SourceDownload
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import kotlin.random.Random

class HackageSourcesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun packageAndDestinationAreSeparateArguments() {
        val seed = 15328
        val random = Random(seed)
        val parent = folder.newFolder("project with spaces α").toPath().toRealPath()
        val existing = Files.writeString(parent.resolve("keep.hs"), "keep")
        val paths = mutableSetOf<java.nio.file.Path>()
        val cabal = parent.resolve("tool chain/cabal")
        repeat(100) {
            val pkg = PackageVersion("lib-${random.nextInt(1, 100)}x", List(3) { random.nextInt(100) })
            val download = SourceDownload.prepare(parent, pkg)
            val trace = "seed=$seed pkg=$pkg"
            assertTrue(trace, paths.add(download.directory))
            assertEquals(trace, parent, download.directory.parent)
            val cmd = download.command(cabal)
            assertEquals(trace, cabal.toString(), cmd.exePath)
            assertEquals(trace, download.directory, cmd.workingDirectory)
            assertEquals(trace, listOf("get", "${pkg.name}-${pkg.number}", "--destdir=${download.directory}"), cmd.parametersList.list)
        }
        assertEquals("keep", Files.readString(existing))
        for (name in listOf("--help", "../other", "name with space", "pkg/child")) {
            assertThrows(IllegalArgumentException::class.java) { SourceDownload.prepare(parent, PackageVersion(name, listOf(1))) }
        }
    }

    @Test fun remoteDestinationHasNoSideEffects() {
        val pkg = PackageVersion("lib", listOf(1))
        for (selectedLocal in listOf(true, false)) for (resolvedLocal in listOf(true, false)) {
            val parent = folder.newFolder().toPath().toRealPath()
            val selected = parent.resolve(".")
            val local = { path: java.nio.file.Path ->
                when (path) {
                    selected -> selectedLocal
                    parent -> resolvedLocal
                    else -> error("unexpected destination $path")
                }
            }
            if (selectedLocal && resolvedLocal) {
                assertEquals(parent, SourceDownload.prepare(selected, pkg, local).directory.parent)
            } else {
                assertThrows(IllegalArgumentException::class.java) { SourceDownload.prepare(selected, pkg, local) }
                assertEquals(0L, Files.list(parent).use { it.count() })
            }
        }
    }

    @Test fun pathsStayInsideEachDownload() {
        // Both source types and all eight subsets of three possible file locations.
        val parent = folder.root.toPath()
        for (extension in listOf("hs", "txt")) for (mask in 0 until 8) {
            val download = SourceDownload.prepare(parent, PackageVersion("lib", listOf(1)))
            val root = Files.createDirectory(download.directory.resolve("lib-1"))
            val paths = listOf("Lib.$extension", "src/Inner.$extension", "test/Unit.$extension")
            val present = paths.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            for (name in present) {
                val file = root.resolve(name)
                Files.createDirectories(file.parent)
                Files.writeString(file, "sample")
            }
            val expected = if (extension == "hs") present else emptyList()
            assertEquals("mask=$mask extension=$extension", expected, download.sources {}.map { it.replace('\\', '/') })
            for (name in expected) assertEquals(root.resolve(name), download.resolve(name))
            Files.writeString(download.directory.resolve("outside.hs"), "keep")
            assertNull(download.resolve("../outside.hs"))
        }
    }

    @Test fun skipLinksAndRecheckAfterSelection() {
        if (java.io.File.separatorChar == '\\') return
        val parent = folder.root.toPath()
        val download = SourceDownload.prepare(parent, PackageVersion("lib", listOf(1)))
        val root = Files.createDirectory(download.directory.resolve("lib-1"))
        val outside = Files.writeString(parent.resolve("Outside.hs"), "keep")
        Files.createSymbolicLink(root.resolve("linked.hs"), outside)
        val directory = Files.createDirectory(root.resolve("src"))
        Files.writeString(directory.resolve("Outside.hs"), "inside")
        assertEquals(listOf("src/Outside.hs"), download.sources {})
        Files.move(directory, root.resolve("old"))
        Files.createSymbolicLink(directory, parent)
        assertNull(download.resolve("src/Outside.hs"))
        assertNull(download.resolve("linked.hs"))
    }
}
