package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.ChatSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipInputStream

class ConversationArchiveExporterTest {

    @Test
    fun archiveIncludesTranscriptAndOnlyManagedMediaFiles() {
        val root = Files.createTempDirectory("renai-chat-export").toFile()
        val media = File(root, "media").apply { mkdirs() }
        val image = File(media, "media_photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val audio = File(media, "media_recording.wav").apply { writeText("wave data") }
        val outside = File(root, "private.jpg").apply { writeText("must stay outside") }
        val output = ByteArrayOutputStream()
        val session = ChatSession(id = "s", title = "Portable chat", isIncognito = true)
        val messages = listOf(
            ChatMessage(
                id = "message/../../unsafe",
                role = MessageRole.USER,
                text = "Review this image",
                imageUri = image.absolutePath,
                audioUri = audio.absolutePath,
                documentName = "notes.md",
                documentText = "Text reference content",
                timestamp = 1_700_000_000_000
            ),
            ChatMessage(id = "external", role = MessageRole.USER, text = "Another image", imageUri = outside.absolutePath)
        )

        ConversationArchiveExporter.writeArchive(session, messages, media, output)

        val entries = readArchive(output.toByteArray())
        assertEquals(
            setOf("conversation.json", "conversation.md", "attachments/image_000001.jpg", "attachments/audio_000001.wav", "attachments/document_000001.txt", "README.txt"),
            entries.keys
        )
        assertTrue(entries.getValue("conversation.md").contains("temporary incognito session"))
        assertTrue(entries.getValue("conversation.md").contains("![Image attachment](attachments/image_000001.jpg)"))
        assertTrue(entries.getValue("conversation.md").contains("[Text document attachment: notes.md](attachments/document_000001.txt)"))
        assertFalse(entries.getValue("conversation.md").contains(image.absolutePath))
        assertFalse(entries.getValue("conversation.md").contains(outside.absolutePath))
        assertEquals("wave data", entries.getValue("attachments/audio_000001.wav"))
        assertEquals("Text reference content", entries.getValue("attachments/document_000001.txt"))
        assertTrue(entries.getValue("README.txt").contains("private attachment paths"))
        assertTrue(entries.getValue("conversation.json").contains("renai-conversation"))
    }

    @Test
    fun invalidMediaReferenceRemainsALabeledAttachmentWithoutLeakingPath() {
        val root = Files.createTempDirectory("renai-chat-export-missing").toFile()
        val media = File(root, "media").apply { mkdirs() }
        val external = File(root, "private.jpg").apply { writeText("outside") }
        val output = ByteArrayOutputStream()

        ConversationArchiveExporter.writeArchive(
            ChatSession(id = "s", title = "Missing file"),
            listOf(ChatMessage(role = MessageRole.USER, text = "See", imageUri = external.absolutePath)),
            media,
            output
        )

        val entries = readArchive(output.toByteArray())
        assertEquals(setOf("conversation.json", "conversation.md", "README.txt"), entries.keys)
        assertTrue(entries.getValue("conversation.md").contains("[Image attachment]"))
        assertFalse(entries.getValue("conversation.md").contains(external.absolutePath))
    }

    @Test
    fun archiveFileNameUsesTheSameSafeTitlePolicyAsMarkdownExport() {
        assertEquals("A_ plan__today.zip", ConversationExportFormatter.archiveFileName("A: plan?/today"))
        assertEquals("Renai conversation.zip", ConversationExportFormatter.archiveFileName("  "))
    }

    private fun readArchive(bytes: ByteArray): Map<String, String> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val content = zip.readBytes().toString(StandardCharsets.UTF_8)
                put(entry.name, content)
                zip.closeEntry()
            }
        }
    }
}
