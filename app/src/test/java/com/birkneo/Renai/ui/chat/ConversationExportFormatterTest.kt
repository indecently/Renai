package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.ChatSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationExportFormatterTest {

    @Test
    fun markdownFileNameRemovesProviderInvalidCharactersAndUsesFallback() {
        assertTrue(ConversationExportFormatter.fileName("A: plan?/today") == "A_ plan__today.md")
        assertTrue(ConversationExportFormatter.fileName("  ") == "Renai conversation.md")
        assertTrue(ConversationExportFormatter.fileName("notes.") == "notes.md")
    }

    @Test
    fun markdownExportPreservesChronologicalTextAndLabelsAttachmentsWithoutPaths() {
        val session = ChatSession(id = "s", title = "Planning notes")
        val messages = listOf(
            ChatMessage(
                id = "1",
                role = MessageRole.USER,
                text = "Review this picture",
                imageUri = "file:///private/data/photo.jpg",
                timestamp = 1_700_000_000_000
            ),
            ChatMessage(
                id = "2",
                role = MessageRole.ASSISTANT,
                text = "The image shows a landscape.",
                timestamp = 1_700_000_001_000
            )
        )

        val markdown = ConversationExportFormatter.toMarkdown(session, messages)

        assertTrue(markdown.startsWith("# Planning notes"))
        assertTrue(markdown.indexOf("## User") < markdown.indexOf("## Renai"))
        assertTrue(markdown.contains("[Image attachment]"))
        assertTrue(markdown.contains("The image shows a landscape."))
        assertFalse(markdown.contains("file:///private/data/photo.jpg"))
    }

    @Test
    fun incognitoExportClearlyRetainsItsTemporarySessionLabel() {
        val markdown = ConversationExportFormatter.toMarkdown(
            session = ChatSession(id = "private", title = "Temporary", isIncognito = true),
            messages = emptyList()
        )

        assertTrue(markdown.contains("temporary incognito session"))
    }

    @Test
    fun textDocumentExportNamesTheAttachmentWithoutCopyingItsPrivateContents() {
        val markdown = ConversationExportFormatter.toMarkdown(
            session = ChatSession(id = "s", title = "Reference"),
            messages = listOf(
                ChatMessage(
                    role = MessageRole.USER,
                    text = "Summarize this.",
                    documentName = "notes.md",
                    documentText = "Private document contents"
                )
            )
        )

        assertTrue(markdown.contains("[Text document attachment: notes.md]"))
        assertFalse(markdown.contains("Private document contents"))
    }
}
