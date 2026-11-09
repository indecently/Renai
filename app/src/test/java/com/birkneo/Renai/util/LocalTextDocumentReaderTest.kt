package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTextDocumentReaderTest {
    @Test
    fun parsesUtf8MarkdownAndRemovesBom() {
        val parsed = LocalTextDocumentReader.parse(
            name = "notes.md",
            mimeType = "text/markdown",
            bytes = "\uFEFF# Notes\nHello Renai".toByteArray(Charsets.UTF_8)
        )

        assertEquals("notes.md", parsed.name)
        assertEquals("# Notes\nHello Renai", parsed.text)
    }

    @Test
    fun acceptsTextMimeWithoutAnExtensionAndNormalizesTheDisplayName() {
        val parsed = LocalTextDocumentReader.parse(
            name = "Meeting\nNotes",
            mimeType = "text/plain",
            bytes = "agenda".toByteArray(Charsets.UTF_8)
        )

        assertEquals("Meeting Notes", parsed.name)
        assertEquals("agenda", parsed.text)
    }

    @Test
    fun rejectsBinaryAndOversizedDocuments() {
        val binaryError = runCatching {
            LocalTextDocumentReader.parse("notes.txt", "text/plain", byteArrayOf(65, 0, 66))
        }.exceptionOrNull()
        assertTrue(binaryError?.message.orEmpty().contains("text document"))

        val oversizedError = runCatching {
            LocalTextDocumentReader.parse(
                "large.txt",
                "text/plain",
                ByteArray(LocalTextDocumentReader.MAX_DOCUMENT_BYTES + 1) { 65 }
            )
        }.exceptionOrNull()
        assertTrue(oversizedError?.message.orEmpty().contains("128 KB"))
    }

    @Test
    fun rejectsMalformedUtf8InsteadOfSilentlyChangingDocumentContent() {
        val error = runCatching {
            LocalTextDocumentReader.parse("notes.txt", "text/plain", byteArrayOf(0xC3.toByte(), 0x28))
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("UTF-8"))
    }
}
