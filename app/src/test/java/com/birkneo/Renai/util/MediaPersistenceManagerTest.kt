package com.birkneo.Renai.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaPersistenceManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun orphanCleanupDeletesOnlyUnreferencedManagedMediaFiles() {
        val mediaDirectory = temporaryFolder.newFolder("media")
        val retained = File(mediaDirectory, "media_retained.jpg").apply { writeText("retained") }
        val orphan = File(mediaDirectory, "media_orphan.wav").apply { writeText("orphan") }
        val unrelated = File(mediaDirectory, "notes.txt").apply { writeText("unrelated") }

        val deleted = MediaPersistenceManager.deleteOrphanedMediaFiles(
            mediaDirectory = mediaDirectory,
            referencedPaths = setOf(retained.canonicalPath)
        )

        assertEquals(1, deleted)
        assertTrue(retained.exists())
        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
    }
}
