package com.birkneo.Renai.ai.images

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalImageGenerationHistoryTest {
    @Test
    fun managedGeneratedImagePolicyRejectsPathsOutsideItsPrivateDirectory() {
        val root = Files.createTempDirectory("renai-images").toFile()
        val generated = File(root, "generated").apply { mkdirs() }
        val safeImage = File(generated, "12345678-1234-1234-1234-123456789abc.png")
            .apply { writeBytes(byteArrayOf(1)) }
        val outsideImage = File(root, "12345678-1234-1234-1234-123456789abc.png")
            .apply { writeBytes(byteArrayOf(1)) }

        assertEquals(safeImage.canonicalFile, resolveManagedGeneratedImageFile(generated, safeImage.path))
        assertTrue(runCatching { resolveManagedGeneratedImageFile(generated, outsideImage.path) }.isFailure)
        root.deleteRecursively()
    }

    @Test
    fun acceptsPersistedIntegerSeeds() {
        assertEquals(-731, generatedImageSeedFromHistoryValue(-731))
        assertEquals(2_147_483_647, generatedImageSeedFromHistoryValue(2_147_483_647L))
    }

    @Test
    fun legacyAndInvalidSeedEntriesRemainReadableWithoutARepeatSeed() {
        assertNull(generatedImageSeedFromHistoryValue(null))
        assertNull(generatedImageSeedFromHistoryValue("invalid"))
        assertNull(generatedImageSeedFromHistoryValue(Long.MAX_VALUE))
    }
}
