package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.ChatSession
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationArchiveImporterTest {
    @Test
    fun restoresStructuredMessagesAndManagedAttachments() {
        val root = Files.createTempDirectory("renai-chat-import-roundtrip").toFile()
        val media = File(root, "media").apply { mkdirs() }
        val image = File(media, "media_photo.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val audio = File(media, "media_voice.wav").apply { writeBytes(byteArrayOf(5, 6, 7)) }
        val session = ChatSession(
            id = "source",
            title = "A portable chat",
            isIncognito = true,
            persona = "Patient tutor",
            isReasoningMode = true
        )
        val messages = listOf(
            ChatMessage(
                id = "m1",
                role = MessageRole.USER,
                text = "What is in this picture?",
                imageUri = image.absolutePath,
                audioUri = audio.absolutePath,
                documentName = "notes.txt",
                documentText = "remember this reference",
                timestamp = 1_700_000_000_000
            ),
            ChatMessage(id = "m2", role = MessageRole.ASSISTANT, text = "A cabin.", timestamp = 1_700_000_000_000)
        )
        val output = ByteArrayOutputStream()
        ConversationArchiveExporter.writeArchive(session, messages, media, output)
        val staging = File(root, "staging")

        val restored = ConversationArchiveImporter.extract(ByteArrayInputStream(output.toByteArray()), staging)

        assertEquals("A portable chat", restored.title)
        assertEquals("Patient tutor", restored.persona)
        assertTrue(restored.reasoningMode)
        assertEquals(2, restored.messages.size)
        assertEquals(MessageRole.USER, restored.messages[0].role)
        assertEquals("What is in this picture?", restored.messages[0].text)
        assertEquals("notes.txt", restored.messages[0].documentName)
        assertEquals(byteArrayOf(1, 2, 3, 4).toList(), restored.attachments.getValue("attachments/image_000001.png").readBytes().toList())
        assertEquals(byteArrayOf(5, 6, 7).toList(), restored.attachments.getValue("attachments/audio_000001.wav").readBytes().toList())
        assertEquals("attachments/document_000001.txt", restored.messages[0].documentEntry)
        assertEquals("A cabin.", restored.messages[1].text)
        assertFalse(restored.title.contains("incognito", ignoreCase = true))
    }

    @Test
    fun importsEarlierMarkdownOnlyArchives() {
        val root = Files.createTempDirectory("renai-chat-import-legacy").toFile()
        val zipBytes = zipOf(
            "conversation.md" to """# Earlier chat

## User — 2024-01-01T00:00:00Z

See this picture

![Image attachment](attachments/image_000001.jpg)

## Renai — 2024-01-01T00:00:01Z

I see it.
""".toByteArray(StandardCharsets.UTF_8),
            "attachments/image_000001.jpg" to byteArrayOf(9, 8, 7)
        )

        val restored = ConversationArchiveImporter.extract(ByteArrayInputStream(zipBytes), File(root, "staging"))

        assertEquals("Earlier chat", restored.title)
        assertEquals(2, restored.messages.size)
        assertEquals("See this picture", restored.messages[0].text)
        assertEquals("attachments/image_000001.jpg", restored.messages[0].imageEntry)
        assertEquals(MessageRole.ASSISTANT, restored.messages[1].role)
        assertEquals("I see it.", restored.messages[1].text)
    }

    @Test
    fun streamsLargeMarkdownWhenStructuredManifestIsAvailable() {
        val root = Files.createTempDirectory("renai-chat-import-large-markdown").toFile()
        val output = ByteArrayOutputStream()
        val manifest = """{"format":"renai-conversation","version":1,"session":{"title":"Streaming","persona":null,"reasoningMode":false},"messages":[{"role":"user","text":"kept from manifest","timestamp":1,"image":null,"audio":null,"documentName":null,"document":null}]}"""
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("conversation.json"))
            zip.write(manifest.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("conversation.md"))
            val block = ByteArray(1024 * 1024) { 'x'.code.toByte() }
            repeat(40) { zip.write(block) }
            zip.closeEntry()
        }

        val restored = ConversationArchiveImporter.extract(ByteArrayInputStream(output.toByteArray()), File(root, "staging"))

        assertEquals("kept from manifest", restored.messages.single().text)
        assertTrue(File(root, "staging/conversation.md").length() > 32L * 1024L * 1024L)
        root.deleteRecursively()
    }

    @Test
    fun rejectsUnsafeZipEntryPaths() {
        val root = Files.createTempDirectory("renai-chat-import-unsafe").toFile()
        val zipBytes = zipOf("../escape.txt" to byteArrayOf(1))

        assertThrows(IllegalArgumentException::class.java) {
            ConversationArchiveImporter.extract(ByteArrayInputStream(zipBytes), File(root, "staging"))
        }
        assertFalse(File(root, "escape.txt").exists())
    }

    @Test
    fun rejectsAttachmentsReferencedButMissingFromArchive() {
        val root = Files.createTempDirectory("renai-chat-import-missing-media").toFile()
        val manifest = """{"format":"renai-conversation","version":1,"session":{"title":"Missing","persona":null,"reasoningMode":false},"messages":[{"role":"user","text":"See it","timestamp":1,"image":"attachments/missing.png","audio":null,"documentName":null,"document":null}]}"""
        val zipBytes = zipOf("conversation.json" to manifest.toByteArray(StandardCharsets.UTF_8))

        assertThrows(IllegalArgumentException::class.java) {
            ConversationArchiveImporter.extract(ByteArrayInputStream(zipBytes), File(root, "staging"))
        }
    }

    @Test
    fun rejectsOversizedMessageTextBeforeRestoringIt() {
        val root = Files.createTempDirectory("renai-chat-import-large-message").toFile()
        val messageText = "x".repeat(1_000_001)
        val manifest = """{"format":"renai-conversation","version":1,"session":{"title":"Large","persona":null,"reasoningMode":false},"messages":[{"role":"user","text":"$messageText","timestamp":1,"image":null,"audio":null,"documentName":null,"document":null}]}"""
        val zipBytes = zipOf("conversation.json" to manifest.toByteArray(StandardCharsets.UTF_8))

        assertThrows(IllegalArgumentException::class.java) {
            ConversationArchiveImporter.extract(ByteArrayInputStream(zipBytes), File(root, "staging"))
        }
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
