package io.github.nagatatz.haskellmodern

import io.github.nagatatz.haskellmodern.lsp.hlsFileUri
import io.github.nagatatz.haskellmodern.lsp.mappedTargetOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.URI
import kotlin.random.Random

class HlsFileUriTest {
    @Test
    fun missingRootFallsBackWithoutSwallowingCancellation() {
        assertEquals("/work", mappedTargetOrNull { "/work" })
        assertNull(mappedTargetOrNull<String> { throw NoSuchElementException("No bound root") })
        assertNull(mappedTargetOrNull<String> { throw IllegalArgumentException("Invalid path") })
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            mappedTargetOrNull<String> { throw java.util.concurrent.CancellationException() }
        }
    }

    @Test
    fun absoluteTargetPaths() {
        assertEquals("file:///src/A%20B%23%3F%25.hs", hlsFileUri("/src/A B#?%.hs", false))
        assertEquals("file:///C:/lib/A.hs", hlsFileUri("C:\\lib\\A.hs", true))
        assertEquals("file:///a%5Cb", hlsFileUri("/a\\b", false))
        assertThrows(IllegalArgumentException::class.java) { hlsFileUri("relative.hs", false) }
    }

    private fun checkPath(path: String) {
        val uri = URI(hlsFileUri(path, false))
        assertEquals("file", uri.scheme)
        assertNull(uri.rawAuthority)
        assertNull(uri.query)
        assertNull(uri.fragment)
        assertEquals(path, uri.path)
    }

    @Test
    fun reservedCharactersRoundTrip() {
        checkPath("/src/e\u0301.hs")
        checkPath("/src/é.hs")
        checkPath("/src/📁/Main.hs")
        val alphabet = "a #%?+あ\\"
        for (first in alphabet) for (second in alphabet) checkPath("/src/$first$second.hs")
        val seed = 160261
        val random = Random(seed)
        repeat(256) {
            val name = List(random.nextInt(1, 33)) { alphabet.random(random) }.joinToString("")
            checkPath("/src/$name.hs")
        }
    }
}
