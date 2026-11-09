package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationBranchTest {
    @Test
    fun branchCopiesOnlyMessagesThroughTheSelectedPointInChronologicalOrder() {
        val later = ChatMessage(id = "later", role = MessageRole.ASSISTANT, text = "future", timestamp = 30L)
        val selected = ChatMessage(
            id = "selected",
            role = MessageRole.USER,
            text = "branch from here",
            imageUri = "/files/media/media_photo.jpg",
            documentName = "notes.md",
            documentText = "reference content",
            timestamp = 20L
        )
        val earlier = ChatMessage(id = "earlier", role = MessageRole.ASSISTANT, text = "past", timestamp = 10L)
        val generatedIds = ArrayDeque(listOf("branch-1", "branch-2"))

        val branch = branchMessagesThroughTarget(
            messages = listOf(later, selected, earlier),
            targetMessageId = selected.id,
            idFactory = { generatedIds.removeFirst() }
        )

        assertEquals(listOf("branch-1", "branch-2"), branch?.map { it.id })
        assertEquals(listOf("past", "branch from here"), branch?.map { it.text })
        assertEquals(listOf(10L, 20L), branch?.map { it.timestamp })
        assertEquals(selected.imageUri, branch?.last()?.imageUri)
        assertEquals(selected.documentText, branch?.last()?.documentText)
        assertTrue(branch?.none { it.id == "later" } == true)
    }

    @Test
    fun missingBranchPointReturnsNull() {
        assertNull(
            branchMessagesThroughTarget(
                messages = listOf(ChatMessage(id = "only", role = MessageRole.USER, text = "hello")),
                targetMessageId = "missing"
            )
        )
    }

    @Test
    fun branchRequestsAnotherAnswerOnlyWhenItEndsAtAUserPrompt() {
        val userMessage = ChatMessage(id = "user", role = MessageRole.USER, text = "Explain this")
        val assistantMessage = ChatMessage(id = "assistant", role = MessageRole.ASSISTANT, text = "An answer")

        assertEquals("user", branchResponseMessageId(listOf(userMessage)))
        assertNull(branchResponseMessageId(listOf(userMessage, assistantMessage)))
    }
}
