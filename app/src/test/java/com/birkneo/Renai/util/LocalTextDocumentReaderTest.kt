package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    @Test
    fun extractsReadableHtmlAndDropsScriptsAndStyles() {
        val parsed = LocalTextDocumentReader.parse(
            name = "page.html",
            mimeType = "text/html",
            bytes = """
                <html><head><title>Local notes</title><style>.secret { color: red }</style></head>
                <body><main><h1>Heading &amp; summary</h1><script>ignoreThis()</script><p>Useful content</p></main></body></html>
            """.trimIndent().toByteArray(Charsets.UTF_8)
        )

        assertEquals("Title: Local notes\n\nHeading & summary Useful content", parsed.text)
        assertTrue(!parsed.text.contains("ignoreThis"))
        assertTrue(!parsed.text.contains("color: red"))
    }

    @Test
    fun routesPdfTextThroughTheExistingDocumentAttachmentPath() {
        val bytes = byteArrayOf('%'.code.toByte(), 'P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte())
        var receivedBytes: ByteArray? = null

        val parsed = LocalTextDocumentReader.parse(
            name = "brief.pdf",
            mimeType = "application/pdf",
            bytes = bytes,
            pdfTextExtractor = { source ->
                receivedBytes = source
                "PDF heading\nUseful content"
            }
        )

        assertEquals("brief.pdf", parsed.name)
        assertEquals("PDF heading\nUseful content", parsed.text)
        assertTrue(receivedBytes!!.contentEquals(bytes))
    }

    @Test
    fun boundedPdfWriterStopsAtTheCharacterBudget() {
        val output = BoundedPdfTextWriter(maximumCharacters = 5)
        val error = runCatching { output.write("abcdef".toCharArray(), 0, 6) }.exceptionOrNull()

        assertTrue(error is IOException)
        assertEquals("abcde", output.text())
    }

    @Test
    fun rejectsOversizedPdfBeforeExtraction() {
        var extractorCalled = false
        val error = runCatching {
            LocalTextDocumentReader.parse(
                name = "large.pdf",
                mimeType = "application/pdf",
                bytes = ByteArray(LocalTextDocumentReader.MAX_PDF_BYTES + 1),
                pdfTextExtractor = {
                    extractorCalled = true
                    "unreachable"
                }
            )
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("16 MB"))
        assertTrue(!extractorCalled)
    }

    @Test
    fun reportsImageOnlyPdfAsUnsupportedSelectableText() {
        val error = runCatching {
            LocalTextDocumentReader.parse(
                name = "scan.pdf",
                mimeType = "application/pdf",
                bytes = byteArrayOf(1),
                pdfTextExtractor = { " \n" }
            )
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("no selectable text"))
    }

    @Test
    fun extractsWordParagraphsTabsAndLineBreaksOnDevice() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Project</w:t></w:r><w:r><w:tab/><w:t>notes</w:t></w:r></w:p>
                <w:p><w:r><w:t>Second paragraph</w:t><w:br/><w:t>continuation</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()

        val parsed = LocalTextDocumentReader.parse(
            name = "brief.docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            bytes = createWordArchive(xml)
        )

        assertEquals("brief.docx", parsed.name)
        assertEquals("Project\tnotes\nSecond paragraph\ncontinuation", parsed.text)
    }

    @Test
    fun rejectsWordDocumentsWithExternalEntityDeclarations() {
        val xml = """
            <!DOCTYPE w:document [<!ENTITY xxe SYSTEM "file:///private.txt">]>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        val error = runCatching {
            LocalTextDocumentReader.parse("private.docx", null, createWordArchive(xml))
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("Word document"))
    }

    @Test
    fun enforcesExtractedWordTextLimit() {
        val xml = """
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>${"x".repeat(LocalTextDocumentReader.MAX_DOCUMENT_BYTES + 1)}</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        val error = runCatching {
            LocalTextDocumentReader.parse("large.docx", null, createWordArchive(xml))
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("128 KB"))
    }

    private fun createWordArchive(documentXml: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
