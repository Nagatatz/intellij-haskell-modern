package io.github.nagatatz.haskellmodern.lsp

import java.net.URI

/** Encode the target host's absolute path without interpreting it on the IDE host. */
internal fun hlsFileUri(path: String, windows: Boolean): String {
    val target = if (windows) path.replace('\\', '/') else path
    val absolute = if (windows && target.getOrNull(1) == ':') "/$target" else target
    require(absolute.startsWith('/')) { "Expected an absolute HLS path" }
    return URI("file", "", absolute, null).toASCIIString()
}
