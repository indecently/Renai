package com.birkneo.Renai.util

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal object WallpaperStorage {
    fun replaceAtomically(input: InputStream?, destination: File): File {
        val source = input ?: throw IOException("The selected image is no longer available.")
        val parent = destination.absoluteFile.parentFile
            ?: throw IOException("Could not access wallpaper storage.")
        val temporary = File(parent, ".${destination.name}.${UUID.randomUUID()}.tmp")

        try {
            if (!parent.isDirectory && !parent.mkdirs()) {
                throw IOException("Could not create wallpaper storage.")
            }
            source.use { inputStream ->
                FileOutputStream(temporary).use { output ->
                    inputStream.copyTo(output)
                    if (temporary.length() == 0L) throw IOException("The selected image is empty.")
                    output.fd.sync()
                }
            }

            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return destination
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            temporary.delete()
            throw cancelled
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }
}
