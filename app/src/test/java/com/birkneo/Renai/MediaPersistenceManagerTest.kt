package com.birkneo.Renai

import com.birkneo.Renai.util.MediaPersistenceManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files

class MediaPersistenceManagerTest {

    @Test
    fun missingProviderStreamDoesNotCreateAPlaceholderMediaFile() {
        val directory = Files.createTempDirectory("renai-media-missing-").toFile()
        try {
            assertNull(
                MediaPersistenceManager.copyStreamToManagedMedia(
                    input = null,
                    mediaDirectory = directory,
                    extension = "jpg"
                )
            )
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun mediaIsPublishedOnlyAfterTheCompleteStreamCopies() {
        val directory = Files.createTempDirectory("renai-media-").toFile()
        try {
            val bytes = byteArrayOf(1, 2, 3, 4)
            val saved = MediaPersistenceManager.copyStreamToManagedMedia(
                input = ByteArrayInputStream(bytes),
                mediaDirectory = directory,
                extension = "WAV"
            )

            assertNotNull(saved)
            val savedFile = requireNotNull(saved)
            assertTrue(savedFile.name.startsWith("media_"))
            assertTrue(savedFile.name.endsWith(".wav"))
            assertArrayEquals(bytes, savedFile.readBytes())
            assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun failedCopyLeavesNoPublishedFileOrTemporaryResidue() {
        val directory = Files.createTempDirectory("renai-media-failure-").toFile()
        val failingInput = object : InputStream() {
            private var delivered = false
            override fun read(): Int {
                if (!delivered) {
                    delivered = true
                    return 42
                }
                throw IllegalStateException("simulated provider failure")
            }
        }

        try {
            val saved = MediaPersistenceManager.copyStreamToManagedMedia(
                input = failingInput,
                mediaDirectory = directory,
                extension = "jpg"
            )

            assertNull(saved)
            assertFalse(directory.listFiles().orEmpty().any { it.name.startsWith("media_") })
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun strictPersistenceDoesNotReturnAnUnmanagedSourceAfterCopyFailure() {
        val directory = Files.createTempDirectory("renai-media-strict-failure-").toFile()
        val failingInput = object : InputStream() {
            private var delivered = false
            override fun read(): Int {
                if (!delivered) {
                    delivered = true
                    return 7
                }
                throw IllegalStateException("simulated provider failure")
            }
        }

        try {
            val error = runCatching {
                MediaPersistenceManager.persistStreamOrThrow(failingInput, directory, "wav")
            }.exceptionOrNull()

            assertTrue(error is com.birkneo.Renai.util.MediaPersistenceException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun oversizedAttachmentIsRejectedAndTemporaryCopyIsRemoved() {
        val directory = Files.createTempDirectory("renai-media-limit-").toFile()
        try {
            val error = runCatching {
                MediaPersistenceManager.persistStreamOrThrow(
                    input = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
                    mediaDirectory = directory,
                    extension = "jpg",
                    maximumBytes = 3
                )
            }.exceptionOrNull()

            assertTrue(error is com.birkneo.Renai.util.MediaPersistenceException)
            assertTrue(error?.message?.contains("3 bytes limit") == true)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun extensionSanitizationCannotEscapeManagedDirectory() {
        val directory = Files.createTempDirectory("renai-media-extension-").toFile()
        try {
            val saved = MediaPersistenceManager.copyStreamToManagedMedia(
                input = ByteArrayInputStream(byteArrayOf(7)),
                mediaDirectory = directory,
                extension = "../../txt"
            )

            assertNotNull(saved)
            val savedFile = requireNotNull(saved)
            assertTrue(savedFile.canonicalFile.parentFile == directory.canonicalFile)
            assertTrue(savedFile.extension == "txt")
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun orphanCleanupPreservesReferencedMediaAndDeletesOnlyManagedFiles() {
        val directory = Files.createTempDirectory("renai-media-orphans-").toFile()
        try {
            val referenced = File(directory, "media_saved.jpg").apply { writeText("keep") }
            val orphan = File(directory, "media_orphan.jpg").apply { writeText("delete") }
            val unrelated = File(directory, "user-file.jpg").apply { writeText("keep") }
            val interrupted = File(directory, ".media_partial.tmp").apply { writeText("delete") }

            val deleted = MediaPersistenceManager.deleteOrphanedMediaFiles(
                mediaDirectory = directory,
                referencedPaths = setOf(referenced.absolutePath)
            )

            assertTrue(deleted == 2)
            assertTrue(referenced.exists())
            assertFalse(orphan.exists())
            assertTrue(unrelated.exists())
            assertFalse(interrupted.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
