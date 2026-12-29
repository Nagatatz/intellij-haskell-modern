package io.github.nagatatz.haskellmodern.lsp

import com.intellij.platform.eel.path.EelPathException
import java.net.URI

/** Encode the target host's absolute path without interpreting it on the IDE host. */
internal fun hlsFileUri(path: String, windows: Boolean): String {
    val target = if (windows) path.replace('\\', '/') else path
    val absolute = if (windows && target.getOrNull(1) == ':') "/$target" else target
    require(absolute.startsWith('/')) { "Expected an absolute HLS path" }
    // URI.toASCIIString normalizes Unicode, which changes some Linux filenames.
    val escaped = URI("file", "", absolute, null).toString()
    val hex = "0123456789ABCDEF"
    return buildString {
        for (byte in escaped.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xff
            if (value < 128) append(value.toChar())
            else append('%').append(hex[value ushr 4]).append(hex[value and 15])
        }
    }
}

/** Eel may lack a bound root during host startup. Let the IDE map that file instead. */
internal inline fun <T> mappedTargetOrNull(resolve: () -> T): T? = try {
    resolve()
} catch (_: NoSuchElementException) {
    null
} catch (_: EelPathException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
