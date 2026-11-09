package com.birkneo.Renai.data.repository

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.dao.ChatDao
import com.birkneo.Renai.data.entity.ChatSession
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatRepositoryIncognitoTest {
    private val sessionId = "incognito-session"

    @Test
    fun transcriptEditsUpdateVolatileMessagesAndOnlyInvalidateCoveredDigest() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        val compactedMessage = ChatMessage(
            id = "older",
            role = MessageRole.USER,
            text = "original text",
            timestamp = 1L
        )
        val currentVoiceMessage = ChatMessage(
            id = "voice-note",
            role = MessageRole.USER,
            text = "",
            audioUri = "memory://voice-note",
            timestamp = 2L
        )
        repository.insertMessage(sessionId, compactedMessage)
        repository.insertMessage(sessionId, currentVoiceMessage)
        repository.saveConversationDigest(sessionId, "Earlier continuity", compactedMessage)

        repository.updateMessageText(sessionId, currentVoiceMessage.id, "recognized words")

        assertEquals("Earlier continuity", repository.getConversationDigest(sessionId).text)
        assertEquals("recognized words", repository.getRecentMessages(sessionId, 10).last().text)

        repository.updateMessageText(sessionId, compactedMessage.id, "corrected older text")

        assertEquals("", repository.getConversationDigest(sessionId).text)
        assertEquals("corrected older text", repository.getRecentMessages(sessionId, 10).first().text)
    }

    @Test
    fun deletingRecentUncompactedMessageKeepsDigestButDeletingCoveredMessageClearsIt() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        val compactedMessage = ChatMessage(
            id = "older",
            role = MessageRole.USER,
            text = "covered",
            timestamp = 1L
        )
        val recentMessage = ChatMessage(
            id = "recent",
            role = MessageRole.USER,
            text = "not yet summarized",
            timestamp = 2L
        )
        repository.insertMessage(sessionId, compactedMessage)
        repository.insertMessage(sessionId, recentMessage)
        repository.saveConversationDigest(sessionId, "Earlier continuity", compactedMessage)

        repository.deleteMessageById(sessionId, recentMessage.id)

        assertEquals("Earlier continuity", repository.getConversationDigest(sessionId).text)
        assertEquals(listOf(compactedMessage.id), repository.getRecentMessages(sessionId, 10).map { it.id })

        repository.deleteMessageById(sessionId, compactedMessage.id)

        assertEquals("", repository.getConversationDigest(sessionId).text)
        assertEquals(emptyList<String>(), repository.getRecentMessages(sessionId, 10).map { it.id })
    }

    private fun incognitoDao(): ChatDao {
        val session = ChatSession(id = sessionId, title = "Incognito", isIncognito = true)
        return Proxy.newProxyInstance(
            ChatDao::class.java.classLoader,
            arrayOf(ChatDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getSessionById" -> session
                else -> error("Unexpected DAO call in incognito repository test: ${method.name}")
            }
        } as ChatDao
    }
}
