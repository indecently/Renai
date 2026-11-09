package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.entity.ChatSession
import java.io.File
import java.io.FileInputStream
import java.io.OutputStreamWriter
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Writes a portable transcript archive without including app-private absolute media paths. */
internal object ConversationArchiveExporter {
    const val MAX_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 8L * 1024L * 1024L
    private const val MAX_MESSAGE_TEXT_CHARS = 1_000_000
    private const val MEDIA_DIRECTORY_NAME = "media"

    fun writeArchive(
        session: ChatSession,
        messages: List<ChatMessage>,
        mediaDirectory: File,
        output: OutputStream
    ) {
        require(messages.size <= 100_000) { "This conversation contains too many messages to export as one archive." }
        require(messages.all { it.text.length <= MAX_MESSAGE_TEXT_CHARS }) {
            "A message is too large to restore from a conversation archive."
        }
        val safeMediaDirectory = mediaDirectory.canonicalFile
        val archiveAttachments = mutableListOf<ArchiveAttachment>()
        val linksByMessageId = mutableMapOf<String, MutableMap<String, String>>()

        messages.forEachIndexed { index, message ->
            val sequence = (index + 1).toString().padStart(6, '0')
            message.imageUri?.let { path ->
                managedAttachment(safeMediaDirectory, path)?.let { file ->
                    addAttachment(archiveAttachments, linksByMessageId, sequence, message.id, "image", file)
                }
            }
            message.audioUri?.let { path ->
                managedAttachment(safeMediaDirectory, path)?.let { file ->
                    addAttachment(archiveAttachments, linksByMessageId, sequence, message.id, "audio", file)
                }
            }
            message.documentText?.takeIf { it.isNotBlank() }?.let { text ->
                val entryName = "attachments/document_$sequence.txt"
                archiveAttachments += ArchiveAttachment(entryName, file = null, text = text)
                linksByMessageId.getOrPut(message.id, ::mutableMapOf)["document"] = entryName
            }
        }

        val markdown = ConversationExportFormatter.toMarkdown(session, messages, linksByMessageId)
        val markdownByteCount = utf8ByteLength(markdown)
        require(markdownByteCount <= MAX_UNCOMPRESSED_BYTES) {
            "This conversation is too large to export as one archive."
        }
        var bytesWritten = 0L
        val manifest = buildManifest(session, messages, linksByMessageId)
        val manifestBytes = manifest.toByteArray(StandardCharsets.UTF_8)
        require(manifestBytes.size.toLong() <= MAX_MANIFEST_BYTES) {
            "This conversation has too much message text to restore from an archive."
        }

        ZipOutputStream(output.buffered()).use { zip ->
            bytesWritten = writeBytesEntry(zip, "conversation.json", manifestBytes, bytesWritten)
            bytesWritten = writeTextEntry(zip, "conversation.md", markdown, bytesWritten, markdownByteCount)
            for (attachment in archiveAttachments) {
                val file = attachment.file
                if (file != null) {
                    bytesWritten = writeFileEntry(zip, attachment.entryName, file, bytesWritten)
                } else {
                    val textBytes = attachment.text.orEmpty().toByteArray(StandardCharsets.UTF_8)
                    bytesWritten = writeBytesEntry(zip, attachment.entryName, textBytes, bytesWritten)
                }
            }
            val readme = """Renai conversation archive

Contents:
- conversation.json: structured transcript data used when restoring this archive
- conversation.md: transcript with links to exported attachments
- attachments/: images, audio, and text document context available in the conversation

Incognito conversations are marked in the transcript. The exporter does not add the source device's private attachment paths.
""".toByteArray(StandardCharsets.UTF_8)
            writeBytesEntry(zip, "README.txt", readme, bytesWritten)
        }
    }

    private fun buildManifest(
        session: ChatSession,
        messages: List<ChatMessage>,
        linksByMessageId: Map<String, Map<String, String>>
    ): String = buildJsonObject {
        put("format", "renai-conversation")
        put("version", 1)
        putJsonObject("session") {
            put("title", session.title)
            put("persona", session.persona?.let(::JsonPrimitive) ?: JsonNull)
            put("reasoningMode", session.isReasoningMode)
        }
        putJsonArray("messages") {
            messages.forEach { message ->
                val links = linksByMessageId[message.id].orEmpty()
                add(buildJsonObject {
                    put("role", if (message.role == com.birkneo.Renai.data.MessageRole.USER) "user" else "assistant")
                    put("text", message.text)
                    put("timestamp", message.timestamp)
                    put("image", links["image"]?.let(::JsonPrimitive) ?: JsonNull)
                    put("audio", links["audio"]?.let(::JsonPrimitive) ?: JsonNull)
                    put("documentName", message.documentName?.let(::JsonPrimitive) ?: JsonNull)
                    put("document", links["document"]?.let(::JsonPrimitive) ?: JsonNull)
                })
            }
        }
    }.toString()

    private fun addAttachment(
        attachments: MutableList<ArchiveAttachment>,
        linksByMessageId: MutableMap<String, MutableMap<String, String>>,
        sequence: String,
        messageId: String,
        kind: String,
        file: File
    ) {
        val extension = file.extension.lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
            ?: "bin"
        val entryName = "attachments/${kind}_$sequence.$extension"
        attachments += ArchiveAttachment(entryName, file, null)
        linksByMessageId.getOrPut(messageId, ::mutableMapOf)[kind] = entryName
    }

    private fun managedAttachment(mediaDirectory: File, rawPath: String): File? = runCatching {
        val path = if (rawPath.startsWith("file://", ignoreCase = true)) {
            java.net.URI(rawPath).path
        } else {
            rawPath
        }
        val file = File(path).canonicalFile
        require(mediaDirectory.name == MEDIA_DIRECTORY_NAME && file.parentFile == mediaDirectory)
        require(file.isFile && file.name.startsWith("media_"))
        file
    }.getOrNull()

    private fun writeBytesEntry(
        zip: ZipOutputStream,
        name: String,
        bytes: ByteArray,
        bytesWritten: Long
    ): Long {
        val nextTotal = bytesWritten + bytes.size
        require(nextTotal <= MAX_UNCOMPRESSED_BYTES) {
            "This conversation exceeds the 512 MB archive limit."
        }
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
        return nextTotal
    }

    private fun writeTextEntry(
        zip: ZipOutputStream,
        name: String,
        text: String,
        bytesWritten: Long,
        textByteCount: Long
    ): Long {
        require(textByteCount <= MAX_UNCOMPRESSED_BYTES - bytesWritten) {
            "This conversation exceeds the 512 MB archive limit."
        }
        zip.putNextEntry(ZipEntry(name))
        OutputStreamWriter(zip, StandardCharsets.UTF_8).apply {
            write(text)
            flush()
        }
        zip.closeEntry()
        return bytesWritten + textByteCount
    }

    private fun utf8ByteLength(value: String): Long {
        var bytes = 0L
        var index = 0
        while (index < value.length) {
            val character = value[index]
            bytes += when {
                character.code <= 0x7F -> 1
                character.code <= 0x7FF -> 2
                character.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate() -> {
                    index++
                    4
                }
                character.isSurrogate() -> 1
                else -> 3
            }
            index++
        }
        return bytes
    }

    private fun writeFileEntry(
        zip: ZipOutputStream,
        name: String,
        file: File,
        bytesWritten: Long
    ): Long {
        require(file.length() <= MAX_UNCOMPRESSED_BYTES - bytesWritten) {
            "This conversation exceeds the 512 MB archive limit."
        }
        zip.putNextEntry(ZipEntry(name))
        var total = bytesWritten
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= MAX_UNCOMPRESSED_BYTES) {
                    "This conversation exceeds the 512 MB archive limit."
                }
                zip.write(buffer, 0, read)
            }
        }
        zip.closeEntry()
        return total
    }

    private data class ArchiveAttachment(
        val entryName: String,
        val file: File?,
        val text: String?
    )
}
