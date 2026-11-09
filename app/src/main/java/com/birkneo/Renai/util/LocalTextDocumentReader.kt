package com.birkneo.Renai.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.birkneo.Renai.data.TextDocumentAttachment
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Reads a bounded, user-selected text document into a message for local inference. */
object LocalTextDocumentReader {
    const val MAX_DOCUMENT_BYTES = 128 * 1024

    private val allowedExtensions = setOf(
        "txt", "md", "markdown", "rst", "log", "csv", "json", "xml", "yaml", "yml",
        "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx", "html", "htm", "css",
        "sh", "sql", "toml", "ini", "properties", "gradle"
    )

    fun read(context: Context, uri: Uri): TextDocumentAttachment {
        val resolver = context.applicationContext.contentResolver
        val mimeType = resolver.getType(uri)?.lowercase()
        val name = queryDisplayName(context, uri)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= MAX_DOCUMENT_BYTES) {
                    "Text attachments must be 128 KB or smaller."
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: throw IllegalArgumentException("Renai could not open that document.")

        return parse(name, mimeType, bytes)
    }

    internal fun parse(name: String, mimeType: String?, bytes: ByteArray): TextDocumentAttachment {
        require(bytes.size <= MAX_DOCUMENT_BYTES) { "Text attachments must be 128 KB or smaller." }
        val extension = name.substringAfterLast('.', "").lowercase()
        val looksTextual = mimeType?.startsWith("text/") == true || mimeType in setOf(
            "application/json",
            "application/xml",
            "application/x-yaml"
        )
        require(extension in allowedExtensions || looksTextual) {
            "Choose a text, Markdown, code, JSON, CSV, or XML file."
        }

        require(bytes.isNotEmpty()) { "That document is empty." }
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
                .removePrefix("\uFEFF")
        } catch (error: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("Text attachments must use UTF-8 encoding.", error)
        }
        require('\u0000' !in text) { "That file does not appear to be a text document." }
        require(text.isNotBlank()) { "That document is empty." }
        val safeName = name.lineSequence().joinToString(" ").trim().take(120).ifBlank { "Text document" }
        return TextDocumentAttachment(name = safeName, text = text)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.applicationContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) cursor.getString(nameIndex) else null
                } else null
            }
        }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Text document"
    }
}
