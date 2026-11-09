package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.MessageRole
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class ArchivedConversationMessage(
    val role: MessageRole,
    val text: String,
    val timestamp: Long,
    val imageEntry: String? = null,
    val audioEntry: String? = null,
    val documentName: String? = null,
    val documentEntry: String? = null
)

internal data class ExtractedConversationArchive(
    val title: String,
    val persona: String?,
    val reasoningMode: Boolean,
    val messages: List<ArchivedConversationMessage>,
    val attachments: Map<String, File>
)

/** Extracts only known archive content into a caller-owned temporary directory. */
internal object ConversationArchiveImporter {
    const val MAX_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
    private const val MAX_ENTRIES = 20_002
    private const val MAX_MANIFEST_BYTES = 8L * 1024L * 1024L
    private const val MAX_LEGACY_MARKDOWN_BYTES = 32L * 1024L * 1024L
    private const val MAX_MESSAGE_TEXT_CHARS = 1_000_000
    private val safeAttachmentName = Regex("attachments/[A-Za-z0-9][A-Za-z0-9._-]{0,180}")
    private val legacyTurnHeader = Regex("(?m)^## (User|Renai) — (.+)$")
    private val imageLink = Regex("!\\[Image attachment]\\((attachments/[A-Za-z0-9][A-Za-z0-9._-]{0,180})\\)")
    private val audioLink = Regex("\\[Audio attachment]\\((attachments/[A-Za-z0-9][A-Za-z0-9._-]{0,180})\\)")
    private val documentLink = Regex("\\[Text document attachment: ([^]\\r\\n]*)]\\((attachments/[A-Za-z0-9][A-Za-z0-9._-]{0,180})\\)")

    fun extract(input: InputStream, stagingDirectory: File): ExtractedConversationArchive {
        require(!stagingDirectory.exists() || stagingDirectory.isDirectory) {
            "The temporary import location is not a directory."
        }
        require(stagingDirectory.isDirectory || stagingDirectory.mkdirs()) {
            "Could not prepare temporary space for this archive."
        }
        val root = stagingDirectory.canonicalFile
        val attachments = linkedMapOf<String, File>()
        var manifestText: String? = null
        var markdownFile: File? = null
        var readmeSeen = false
        var totalBytes = 0L
        var entryCount = 0

        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "This archive contains too many files." }
                val name = entry.name
                require(isSafeEntryName(name)) { "This archive contains an unsafe file path." }
                if (entry.isDirectory) {
                    require(name == "attachments/") { "This archive contains an unexpected folder." }
                    zip.closeEntry()
                    continue
                }

                when {
                    name == "conversation.json" -> {
                        require(manifestText == null) { "This archive contains duplicate conversation data." }
                        val bytes = readBounded(zip, MAX_MANIFEST_BYTES, totalBytes)
                        totalBytes += bytes.size
                        manifestText = bytes.toString(StandardCharsets.UTF_8)
                    }
                    name == "conversation.md" -> {
                        require(markdownFile == null) { "This archive contains duplicate transcripts." }
                        val destination = File(root, "conversation.md")
                        totalBytes += copyEntryToFile(zip, destination, MAX_UNCOMPRESSED_BYTES - totalBytes)
                        markdownFile = destination
                    }
                    name == "README.txt" -> {
                        require(!readmeSeen) { "This archive contains duplicate readme files." }
                        totalBytes += discardEntry(zip, MAX_UNCOMPRESSED_BYTES - totalBytes)
                        readmeSeen = true
                    }
                    safeAttachmentName.matches(name) -> {
                        require(name !in attachments) { "This archive contains duplicate attachments." }
                        val destination = File(root, name).canonicalFile
                        require(destination.parentFile == File(root, "attachments").canonicalFile) {
                            "This archive contains an unsafe file path."
                        }
                        destination.parentFile?.mkdirs()
                        totalBytes += copyEntryToFile(zip, destination, MAX_UNCOMPRESSED_BYTES - totalBytes)
                        attachments[name] = destination
                    }
                    else -> error("This is not a supported Renai conversation archive.")
                }
                require(totalBytes <= MAX_UNCOMPRESSED_BYTES) {
                    "This archive expands beyond the 512 MB import limit."
                }
                zip.closeEntry()
            }
        }

        val imported = manifestText?.let { parseManifest(it, attachments) }
            ?: run {
                val legacyTranscript = markdownFile ?: error("This archive has no conversation transcript.")
                require(legacyTranscript.length() <= MAX_LEGACY_MARKDOWN_BYTES) {
                    "This older archive transcript exceeds the 32 MB restore limit."
                }
                parseLegacyMarkdown(legacyTranscript.readText(StandardCharsets.UTF_8), attachments)
            }
        require(imported.messages.isNotEmpty()) { "This archive contains no messages to restore." }
        return imported.copy(attachments = attachments)
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith('/') || '\\' in name || name.split('/').any { it == ".." || it == "." }) {
            return false
        }
        return name in setOf("conversation.json", "conversation.md", "README.txt", "attachments/") ||
            safeAttachmentName.matches(name)
    }

    private fun readBounded(input: InputStream, entryLimit: Long, alreadyRead: Long): ByteArray {
        val limit = minOf(entryLimit, MAX_UNCOMPRESSED_BYTES - alreadyRead)
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(read.toLong() <= limit - output.size()) {
                "The conversation manifest exceeds the supported size."
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun copyEntryToFile(input: InputStream, destination: File, maximumBytes: Long): Long {
        require(maximumBytes >= 0L) { "This archive expands beyond the 512 MB import limit." }
        destination.parentFile?.mkdirs()
        var copied = 0L
        FileOutputStream(destination).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                require(read.toLong() <= maximumBytes - copied) {
                    "This archive expands beyond the 512 MB import limit."
                }
                output.write(buffer, 0, read)
                copied += read
            }
        }
        return copied
    }

    private fun discardEntry(input: InputStream, maximumBytes: Long): Long {
        require(maximumBytes >= 0L) { "This archive expands beyond the 512 MB import limit." }
        var consumed = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(read.toLong() <= maximumBytes - consumed) {
                "This archive expands beyond the 512 MB import limit."
            }
            consumed += read
        }
        return consumed
    }

    private fun parseManifest(text: String, attachments: Map<String, File>): ExtractedConversationArchive {
        val root = Json.parseToJsonElement(text).jsonObject
        require(root.string("format") == "renai-conversation") {
            "This archive contains an unsupported conversation format."
        }
        require(root.long("version") == 1L) { "This conversation archive version is not supported." }
        val session = root["session"]?.jsonObject ?: error("This archive is missing conversation details.")
        val title = normalizeTitle(session.string("title"))
        val persona = session.optionalString("persona")?.take(8_000)
        val reasoningMode = session.boolean("reasoningMode")
        val rows = root["messages"]?.jsonArray ?: error("This archive is missing its messages.")
        require(rows.size <= 100_000) { "This archive contains too many messages." }
        val messages = rows.map { row ->
            val value = row.jsonObject
            val role = when (value.string("role")) {
                "user" -> MessageRole.USER
                "assistant" -> MessageRole.ASSISTANT
                else -> error("This archive contains an unknown message role.")
            }
            val messageText = value.string("text")
            require(messageText.length <= MAX_MESSAGE_TEXT_CHARS) {
                "This archive contains an oversized message."
            }
            ArchivedConversationMessage(
                role = role,
                text = messageText,
                timestamp = value.long("timestamp"),
                imageEntry = value.optionalString("image").requireAttachment(attachments),
                audioEntry = value.optionalString("audio").requireAttachment(attachments),
                documentName = value.optionalString("documentName")?.take(512),
                documentEntry = value.optionalString("document").requireAttachment(attachments)
            )
        }
        return ExtractedConversationArchive(title, persona, reasoningMode, messages, attachments)
    }

    private fun parseLegacyMarkdown(
        markdown: String,
        attachments: Map<String, File>
    ): ExtractedConversationArchive {
        val title = normalizeTitle(
            markdown.lineSequence().firstOrNull { it.startsWith("# ") }
                ?.removePrefix("# ").orEmpty()
        )
        val headers = legacyTurnHeader.findAll(markdown).toList()
        require(headers.size <= 100_000) { "This archive contains too many messages." }
        val messages = headers.mapIndexed { index, match ->
            val start = match.range.last + 1
            val end = headers.getOrNull(index + 1)?.range?.first ?: markdown.length
            var body = markdown.substring(start, end).trim()
            val image = imageLink.find(body)?.groupValues?.get(1)?.requireAttachment(attachments)
            val audio = audioLink.find(body)?.groupValues?.get(1)?.requireAttachment(attachments)
            val document = documentLink.find(body)
            val documentEntry = document?.groupValues?.get(2)?.requireAttachment(attachments)
            val documentName = document?.groupValues?.get(1)
            body = imageLink.replace(body, "").let { audioLink.replace(it, "") }
            body = documentLink.replace(body, "").trim()
            require(body.length <= MAX_MESSAGE_TEXT_CHARS) {
                "This archive contains an oversized message."
            }
            ArchivedConversationMessage(
                role = if (match.groupValues[1] == "User") MessageRole.USER else MessageRole.ASSISTANT,
                text = body,
                timestamp = runCatching { Instant.parse(match.groupValues[2]).toEpochMilli() }
                    .getOrDefault(System.currentTimeMillis() + index),
                imageEntry = image,
                audioEntry = audio,
                documentName = documentName,
                documentEntry = documentEntry
            )
        }
        require(messages.isNotEmpty()) { "This archive contains no restorable message sections." }
        return ExtractedConversationArchive(title, persona = null, reasoningMode = false, messages, attachments)
    }

    private fun String?.requireAttachment(attachments: Map<String, File>): String? {
        if (this == null) return null
        require(this in attachments) { "This archive is missing an attachment referenced by a message." }
        return this
    }

    private fun normalizeTitle(value: String): String = value
        .lineSequence().joinToString(" ") { line -> line.filterNot { Character.isISOControl(it) } }
        .trim().take(160).ifBlank { "Imported conversation" }

    private fun kotlinx.serialization.json.JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull ?: error("This archive is missing '$key'.")

    private fun kotlinx.serialization.json.JsonObject.optionalString(key: String): String? =
        this[key]?.takeUnless { it == JsonNull }?.jsonPrimitive?.contentOrNull

    private fun kotlinx.serialization.json.JsonObject.long(key: String): Long =
        this[key]?.jsonPrimitive?.longOrNull ?: error("This archive has an invalid '$key'.")

    private fun kotlinx.serialization.json.JsonObject.boolean(key: String): Boolean =
        this[key]?.jsonPrimitive?.booleanOrNull ?: false
}
