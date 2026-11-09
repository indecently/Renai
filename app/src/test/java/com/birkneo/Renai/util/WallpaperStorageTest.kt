package com.birkneo.Renai.util

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperStorageTest {
    @Test
    fun replacementPublishesTheCompleteNewWallpaper() {
        val directory = Files.createTempDirectory("renai-wallpaper-").toFile()
        try {
            val destination = File(directory, "home_wallpaper.jpg").apply { writeText("old") }
            val expected = byteArrayOf(1, 2, 3, 4, 5)

            val replaced = WallpaperStorage.replaceAtomically(ByteArrayInputStream(expected), destination)

            assertEquals(destination, replaced)
            assertArrayEquals(expected, destination.readBytes())
            assertEquals(listOf(destination), directory.listFiles()?.toList())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun failedReplacementKeepsThePreviousWallpaperAndRemovesTemporaryData() {
        val directory = Files.createTempDirectory("renai-wallpaper-failure-").toFile()
        try {
            val destination = File(directory, "home_wallpaper.jpg").apply { writeText("old wallpaper") }
            val failingInput = object : InputStream() {
                private var delivered = false
                override fun read(): Int {
                    if (!delivered) {
                        delivered = true
                        return 99
                    }
                    throw IllegalStateException("simulated provider failure")
                }
            }

            val error = runCatching { WallpaperStorage.replaceAtomically(failingInput, destination) }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("old wallpaper", destination.readText())
            assertFalse(directory.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        } finally {
            directory.deleteRecursively()
        }
    }
}
