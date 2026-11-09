package com.birkneo.Renai.util

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

object MediaPersistenceManager {
    /** A single imported chat attachment must not be able to consume unbounded app storage. */
    const val MAX_ATTACHMENT_BYTES = 256L * 1024L * 1024L
    private const val BYTES_PER_MEGABYTE = 1024L * 1024L

    /**
     * Copies media from a temporary URI (cache or content provider) to permanent internal storage.
     * Returns the absolute path of the persisted file. Throws if the source cannot be copied so
     * callers do not save a temporary provider URI as though it were durable media.
     */
    fun persistMedia(context: Context, uriString: String?): String? {
        if (uriString == null) return null

        return try {
            val appContext = context.applicationContext
            val uri = Uri.parse(uriString)
            if (isManagedMediaPath(appContext, uri.path ?: uriString)) {
                return File(uri.path ?: uriString).canonicalPath
            }

            val extension = inferExtension(uri, appContext.contentResolver.getType(uri))
            val input = when (uri.scheme?.lowercase()) {
                null, "" -> FileInputStream(uriString)
                "file" -> FileInputStream(uri.path ?: throw MediaPersistenceException("The attachment path is invalid."))
                else -> appContext.contentResolver.openInputStream(uri)
            }
            persistStreamOrThrow(
                input = input,
                mediaDirectory = File(appContext.filesDir, "media"),
                extension = extension,
                maximumBytes = MAX_ATTACHMENT_BYTES
            ).absolutePath
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: MediaPersistenceException) {
            throw error
        } catch (e: Exception) {
            throw MediaPersistenceException("Could not save the attachment. Select it again and retry.", e)
        }
    }

    private fun inferExtension(uri: Uri, mimeType: String?): String {
        val mimeExtension = mimeType?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)
        val pathExtension = uri.lastPathSegment
            ?.substringAfterLast('.', "")
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) }
        val extension = mimeExtension?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) }
            ?: pathExtension
        return when {
            mimeType?.startsWith("audio/", ignoreCase = true) == true -> extension ?: "wav"
            mimeType?.startsWith("image/", ignoreCase = true) == true -> extension ?: "jpg"
            else -> extension ?: "bin"
        }.lowercase()
    }

    private fun isManagedMediaPath(context: Context, path: String): Boolean = runCatching {
        val mediaDirectory = File(context.filesDir, "media").canonicalFile
        val candidate = File(path).canonicalFile
        candidate.isFile && candidate.name.startsWith("media_") && candidate.parentFile == mediaDirectory
    }.getOrDefault(false)

    internal fun copyStreamToManagedMedia(
        input: InputStream?,
        mediaDirectory: File,
        extension: String,
        maximumBytes: Long = MAX_ATTACHMENT_BYTES
    ): File? {
        if (input == null) return null
        require(maximumBytes >= 0L) { "The attachment size limit cannot be negative." }
        val safeExtension = extension.lowercase().filter(Char::isLetterOrDigit).take(8).ifBlank { "bin" }
        val destination = File(mediaDirectory, "media_${UUID.randomUUID()}.$safeExtension")
        val temporary = File(mediaDirectory, ".${destination.name}.tmp")

        return try {
            input.use { source ->
                if (!mediaDirectory.isDirectory && !mediaDirectory.mkdirs()) return null
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copiedBytes = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        if (read.toLong() > maximumBytes - copiedBytes) {
                            val limit = if (maximumBytes % BYTES_PER_MEGABYTE == 0L) {
                                "${maximumBytes / BYTES_PER_MEGABYTE} MB"
                            } else {
                                "$maximumBytes bytes"
                            }
                            throw MediaPersistenceException(
                                "The attachment exceeds the $limit limit."
                            )
                        }
                        output.write(buffer, 0, read)
                        copiedBytes += read
                    }
                    output.fd.sync()
                }
            }

            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), destination.toPath())
            }
            if (destination.isFile && destination.length() > 0L) {
                destination
            } else {
                destination.delete()
                null
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            temporary.delete()
            destination.delete()
            throw cancelled
        } catch (error: MediaPersistenceException) {
            temporary.delete()
            destination.delete()
            throw error
        } catch (_: Exception) {
            temporary.delete()
            destination.delete()
            null
        }
    }

    internal fun persistStreamOrThrow(
        input: InputStream?,
        mediaDirectory: File,
        extension: String,
        maximumBytes: Long = MAX_ATTACHMENT_BYTES
    ): File = copyStreamToManagedMedia(input, mediaDirectory, extension, maximumBytes)
        ?: throw MediaPersistenceException("Could not save the attachment. Select it again and retry.")

    /** Delete only a file directly owned by this app's media directory. */
    fun deleteMedia(context: Context, path: String?) {
        if (path == null) return
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        val mediaDirectory = runCatching { File(context.filesDir, "media").canonicalFile }.getOrNull() ?: return
        if (file.isFile && file.name.startsWith("media_") && file.parentFile == mediaDirectory) {
            file.delete()
        }
    }

    /** Deletes manager-owned media files that no persisted chat message references. */
    fun cleanupOrphanedMedia(context: Context, referencedPaths: Set<String>): Int =
        deleteOrphanedMediaFiles(File(context.filesDir, "media"), referencedPaths)

    internal fun deleteOrphanedMediaFiles(mediaDirectory: File, referencedPaths: Set<String>): Int {
        if (!mediaDirectory.isDirectory) return 0
        val referencedCanonicalPaths = referencedPaths.mapNotNullTo(mutableSetOf()) { path ->
            runCatching { File(path).canonicalPath }.getOrNull()
        }
        var deletedCount = 0
        mediaDirectory.listFiles().orEmpty()
            .filter { file ->
                val canonicalPath = runCatching { file.canonicalPath }.getOrNull()
                val isManagedFile = file.isFile && file.name.startsWith("media_")
                val isInterruptedCopy = file.isFile && file.name.startsWith(".media_") && file.name.endsWith(".tmp")
                (isManagedFile && canonicalPath != null && canonicalPath !in referencedCanonicalPaths) || isInterruptedCopy
            }
            .forEach { file ->
                if (file.delete()) deletedCount++
            }
        return deletedCount
    }
}

class MediaPersistenceException(message: String, cause: Throwable? = null) : IOException(message, cause)
