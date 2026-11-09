package com.birkneo.Renai.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.birkneo.Renai.data.TextDocumentAttachment
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.Writer
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Node
import org.jsoup.Jsoup

/** Reads a bounded, user-selected text document into a message for local inference. */
object LocalTextDocumentReader {
    const val MAX_DOCUMENT_BYTES = 128 * 1024
    const val MAX_WORD_ARCHIVE_BYTES = 8 * 1024 * 1024
    const val MAX_PDF_BYTES = 16 * 1024 * 1024

    private const val MAX_WORD_XML_BYTES = 2 * 1024 * 1024
    private const val MAX_WORD_ARCHIVE_ENTRIES = 1_000
    private const val MAX_WORD_UNCOMPRESSED_BYTES = 16 * 1024 * 1024
    private const val WORD_DOCUMENT_PATH = "word/document.xml"
    private const val WORD_DOCUMENT_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private const val PDF_DOCUMENT_MIME = "application/pdf"
    private const val MAX_PDF_PAGES = 200
    private const val MAX_PDF_MAIN_MEMORY_BYTES = 8L * 1024 * 1024
    private const val MAX_PDF_BUFFER_BYTES = 64L * 1024 * 1024

    @Volatile
    private var pdfResourcesInitialized = false

    private val allowedExtensions = setOf(
        "txt", "md", "markdown", "rst", "log", "csv", "json", "xml", "yaml", "yml",
        "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx", "html", "htm", "css", "docx", "pdf",
        "sh", "sql", "toml", "ini", "properties", "gradle"
    )

    fun read(context: Context, uri: Uri): TextDocumentAttachment {
        val resolver = context.applicationContext.contentResolver
        val mimeType = resolver.getType(uri)?.lowercase()
        val name = queryDisplayName(context, uri)
        val maxBytes = maximumInputBytes(name, mimeType)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= maxBytes) {
                    sizeLimitMessage(name, mimeType)
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: throw IllegalArgumentException("Renai could not open that document.")

        return parse(name, mimeType, bytes) { pdfBytes -> extractPdfDocumentText(context, pdfBytes) }
    }

    internal fun parse(
        name: String,
        mimeType: String?,
        bytes: ByteArray,
        pdfTextExtractor: ((ByteArray) -> String)? = null
    ): TextDocumentAttachment {
        val wordDocument = isWordDocument(name, mimeType)
        val pdfDocument = isPdfDocument(name, mimeType)
        val maxBytes = maximumInputBytes(name, mimeType)
        require(bytes.size <= maxBytes) {
            sizeLimitMessage(name, mimeType)
        }
        val extension = name.substringAfterLast('.', "").lowercase()
        val looksTextual = mimeType?.startsWith("text/") == true || mimeType in setOf(
            "application/json",
            "application/xml",
            "application/x-yaml"
        )
        require(extension in allowedExtensions || looksTextual || wordDocument || pdfDocument) {
            "Choose a text, Markdown, code, Word, PDF, HTML, JSON, CSV, or XML file."
        }

        require(bytes.isNotEmpty()) { "That document is empty." }
        val htmlDocument = extension in setOf("html", "htm") || mimeType == "text/html"
        val decodedText = when {
            wordDocument -> extractWordDocumentText(bytes)
            pdfDocument -> (pdfTextExtractor
                ?: throw IllegalArgumentException("PDF extraction is unavailable.")).invoke(bytes)
            else -> {
                try {
                    StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString()
                        .removePrefix("\uFEFF")
                } catch (error: java.nio.charset.CharacterCodingException) {
                    throw IllegalArgumentException("Text attachments must use UTF-8 encoding.", error)
                }
            }
        }
        val text = if (htmlDocument) extractHtmlText(decodedText) else decodedText
        require('\u0000' !in text) { "That file does not appear to be a text document." }
        require(text.isNotBlank()) {
            if (pdfDocument) "This PDF has no selectable text. Scanned PDFs are not supported yet."
            else "That document is empty."
        }
        val safeName = name.lineSequence().joinToString(" ").trim().take(120).ifBlank { "Text document" }
        return TextDocumentAttachment(name = safeName, text = text)
    }

    private fun isWordDocument(name: String, mimeType: String?): Boolean =
        name.substringAfterLast('.', "").equals("docx", ignoreCase = true) || mimeType == WORD_DOCUMENT_MIME

    private fun isPdfDocument(name: String, mimeType: String?): Boolean =
        name.substringAfterLast('.', "").equals("pdf", ignoreCase = true) || mimeType == PDF_DOCUMENT_MIME

    private fun maximumInputBytes(name: String, mimeType: String?): Int = when {
        isWordDocument(name, mimeType) -> MAX_WORD_ARCHIVE_BYTES
        isPdfDocument(name, mimeType) -> MAX_PDF_BYTES
        else -> MAX_DOCUMENT_BYTES
    }

    private fun sizeLimitMessage(name: String, mimeType: String?): String = when (maximumInputBytes(name, mimeType)) {
        MAX_WORD_ARCHIVE_BYTES -> "Word documents must be 8 MB or smaller."
        MAX_PDF_BYTES -> "PDF documents must be 16 MB or smaller."
        else -> "Text attachments must be 128 KB or smaller."
    }

    internal fun extractPdfDocumentText(context: Context, bytes: ByteArray): String {
        try {
            if (!pdfResourcesInitialized) {
                synchronized(this) {
                    if (!pdfResourcesInitialized) {
                        PDFBoxResourceLoader.init(context.applicationContext)
                        pdfResourcesInitialized = true
                    }
                }
            }
            val memoryUsage = MemoryUsageSetting
                .setupMixed(MAX_PDF_MAIN_MEMORY_BYTES, MAX_PDF_BUFFER_BYTES)
                .setTempDir(context.cacheDir)
            PDDocument.load(ByteArrayInputStream(bytes), memoryUsage).use { document ->
                require(document.numberOfPages in 1..MAX_PDF_PAGES) {
                    "PDFs must contain between 1 and $MAX_PDF_PAGES pages."
                }
                val output = BoundedPdfTextWriter(MAX_DOCUMENT_BYTES)
                try {
                    PDFTextStripper().apply { sortByPosition = true }.writeText(document, output)
                } catch (_: PdfTextLimitReached) {
                    // The writer retained a complete bounded prefix and stopped further extraction.
                }
                return output.text().trim()
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Could not read that PDF. Choose a valid, text-based PDF.", error)
        }
    }

    private fun extractHtmlText(html: String): String {
        val document = Jsoup.parse(html)
        document.select("script, style, noscript, template").remove()
        val title = document.title().trim()
        val bodyText = document.body().text().trim()
        return when {
            title.isNotBlank() && bodyText.isNotBlank() -> "Title: $title\n\n$bodyText"
            title.isNotBlank() -> "Title: $title"
            else -> bodyText
        }
    }

    private fun extractWordDocumentText(bytes: ByteArray): String {
        var documentXml: ByteArray? = null
        var entryCount = 0
        var totalUncompressedBytes = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    require(entryCount <= MAX_WORD_ARCHIVE_ENTRIES) {
                        "That Word document contains too many files."
                    }
                    if (!entry.isDirectory) {
                        val isDocumentXml = entry.name == WORD_DOCUMENT_PATH
                        val output = if (isDocumentXml) ByteArrayOutputStream() else null
                        val buffer = ByteArray(8 * 1024)
                        var entryBytes = 0
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            totalUncompressedBytes += read
                            require(totalUncompressedBytes <= MAX_WORD_UNCOMPRESSED_BYTES) {
                                "That Word document expands beyond the supported size."
                            }
                            if (isDocumentXml) {
                                require(entryBytes <= MAX_WORD_XML_BYTES) {
                                    "The Word document's text data is too large to attach."
                                }
                                output?.write(buffer, 0, read)
                            }
                        }
                        if (isDocumentXml) {
                            documentXml = output?.toByteArray()
                            break
                        }
                    }
                }
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Could not read that Word document. Choose a valid .docx file.", error)
        }

        val xml = documentXml
            ?: throw IllegalArgumentException("That Word document does not contain readable document text.")
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isXIncludeAware = false
                isExpandEntityReferences = false
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
            val paragraphs = document.getElementsByTagNameNS("*", "p")
            buildString {
                for (index in 0 until paragraphs.length) {
                    appendWordParagraph(paragraphs.item(index), this)
                    if (index < paragraphs.length - 1) append('\n')
                    require(length <= MAX_DOCUMENT_BYTES) {
                        "Extracted Word text must be 128 KB or smaller."
                    }
                }
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Could not read that Word document's text.", error)
        }
    }

    private fun appendWordParagraph(node: Node, output: StringBuilder) {
        var child = node.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "t" -> output.append(child.textContent)
                    "tab" -> output.append('\t')
                    "br", "cr" -> output.append('\n')
                    "delText", "instrText" -> Unit
                    else -> appendWordParagraph(child, output)
                }
            }
            child = child.nextSibling
        }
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

internal class BoundedPdfTextWriter(private val maximumCharacters: Int) : Writer() {
    private val content = StringBuilder(minOf(maximumCharacters, 8 * 1024))

    override fun write(buffer: CharArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size)
        val remaining = maximumCharacters - content.length
        if (length > remaining) {
            if (remaining > 0) content.append(buffer, offset, remaining)
            throw PdfTextLimitReached()
        }
        content.append(buffer, offset, length)
    }

    override fun flush() = Unit
    override fun close() = Unit

    fun text(): String = content.toString().let { value ->
        if (value.lastOrNull()?.isHighSurrogate() == true) value.dropLast(1) else value
    }
}

private class PdfTextLimitReached : IOException()
