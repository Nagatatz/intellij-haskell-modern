package io.github.nagatatz.haskellmodern.lsp

import com.intellij.platform.eel.path.EelPath
import com.intellij.platform.eel.provider.EelNioBridgeServiceKt
import java.nio.file.Path

// The 262 Kotlin extensions link to EelPathConversionsKt, which does not exist on 261.
// The public JVM bridge has the same signatures on 261, 262 and 263.
internal fun Path.asEelPath(): EelPath = EelNioBridgeServiceKt.asEelPath(this)

internal fun EelPath.asNioPath(): Path = EelNioBridgeServiceKt.asNioPath(this)
