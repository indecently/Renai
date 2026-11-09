package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationHistoryWindowTest {

    @Test
    fun selectsNewestContiguousMessagesWithinEstimateBudget() {
        val messages = listOf(
            ChatMessage(id = "old", role = MessageRole.USER, text = "old context", timestamp = 1L),
            ChatMessage(id = "middle", role = MessageRole.ASSISTANT, text = "middle context", timestamp = 2L),
            ChatMessage(id = "new", role = MessageRole.USER, text = "latest", timestamp = 3L)
        )
        val newestOnlyCost = "USER: latest\n".length

        val selected = ConversationHistoryWindow.selectMostRecent(
            chronologicalMessages = messages,
            tokenBudget = newestOnlyCost,
            estimateTokens = String::length
        )

        assertEquals(listOf("USER: latest"), selected)
    }

    @Test
    fun preservesAttachmentKindsWhenSeedingOlderTurns() {
        val imageTurn = ChatMessage(
            id = "image",
            role = MessageRole.USER,
            text = "Describe this",
            imageUri = "file:///image.jpg",
            timestamp = 1L
        )
        val audioTurn = ChatMessage(
            id = "audio",
            role = MessageRole.USER,
            text = "",
            audioUri = "file:///audio.wav",
            timestamp = 2L
        )

        val selected = ConversationHistoryWindow.selectMostRecent(
            chronologicalMessages = listOf(imageTurn, audioTurn),
            tokenBudget = 100,
            estimateTokens = { it.length }
        )

        assertTrue(selected.first().contains("[image attached]"))
        assertTrue(selected.last().contains("[audio recording attached]"))
    }

    @Test
    fun zeroHistoryBudgetDoesNotForceAnOverflowingMessage() {
        val selected = ConversationHistoryWindow.selectMostRecent(
            chronologicalMessages = listOf(
                ChatMessage(id = "m1", role = MessageRole.USER, text = "context", timestamp = 1L)
            ),
            tokenBudget = 0,
            estimateTokens = { it.length }
        )

        assertTrue(selected.isEmpty())
    }
}
