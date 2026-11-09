package com.birkneo.Renai.ai.assistant

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantScreenshotStorageTest {
    @Test
    fun legacyCleanupOnlyDeletesUnreferencedAssistantScreenshots() {
        val mediaDirectory = Files.createTempDirectory("renai-assistant-screenshots").toFile()
        val referenced = File(mediaDirectory, "assistant_screen_100.jpg").apply { writeText("used") }
        val orphan = File(mediaDirectory, "assistant_screen_200.jpg").apply { writeText("orphan") }
        val unrelated = File(mediaDirectory, "other_300.jpg").apply { writeText("keep") }
        val nested = File(mediaDirectory, "subdirectory").apply { mkdirs() }
        File(nested, "assistant_screen_400.jpg").writeText("keep")

        val deletedCount = AssistantScreenshotStorage.cleanupUnreferencedLegacyScreenshots(
            mediaDirectory = mediaDirectory,
            referencedPaths = setOf(referenced.canonicalPath)
        )

        assertEquals(1, deletedCount)
        assertTrue(referenced.exists())
        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
        assertTrue(File(nested, "assistant_screen_400.jpg").exists())
        mediaDirectory.deleteRecursively()
    }
}
