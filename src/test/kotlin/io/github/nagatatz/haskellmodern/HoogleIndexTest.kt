package io.github.nagatatz.haskellmodern

import com.intellij.execution.process.ProcessOutput
import io.github.nagatatz.haskellmodern.hoogle.LocalHoogleIndex
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path
import kotlin.random.Random

class HoogleIndexTest {
    @Test fun pathsAndArgumentsAreIndependent() {
        val seed = 15026
        val random = Random(seed)
        repeat(100) {
            val path = Path.of("project ${random.nextInt(1000)}", "a b").toAbsolutePath()
            val executable = path.resolve("bin folder/hoogle").toString()
            val command = LocalHoogleIndex.command(executable, path)
            assertEquals("seed=$seed iteration=$it", executable, command.exePath)
            assertEquals(path, command.workingDirectory)
            assertEquals(listOf("generate", "--local"), command.parametersList.list)
        }
    }

    @Test fun onlySuccessfulCompletionReportsSuccess() {
        for (mask in 0..7) {
            val output = ProcessOutput("", "", mask and 1, mask and 2 != 0, mask and 4 != 0)
            val expected = listOf(
                "Local index updated", "Hoogle failed (exit code 1)", "Hoogle timed out", "Hoogle timed out",
                "Update cancelled", "Update cancelled", "Update cancelled", "Update cancelled",
            )
            assertEquals("mask=$mask", expected[mask], LocalHoogleIndex.status(output))
        }
    }
}
