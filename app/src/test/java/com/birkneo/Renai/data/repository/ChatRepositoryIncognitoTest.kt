package com.birkneo.Renai.data.repository

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.dao.ChatDao
import com.birkneo.Renai.data.entity.ChatSession
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun lastMessageAndIncognitoCleanupUseTheVolatileTranscript() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        val first = ChatMessage(id = "first", role = MessageRole.USER, text = "first", timestamp = 1L)
        val last = ChatMessage(id = "last", role = MessageRole.ASSISTANT, text = "last", timestamp = 2L)
        repository.insertMessage(sessionId, first)
        repository.insertMessage(sessionId, last)
        repository.saveConversationDigest(sessionId, "Earlier continuity", first)

        assertEquals(last.id, repository.getLastMessage(sessionId)?.id)
        repository.deleteMessageById(sessionId, last.id)
        assertEquals(first.id, repository.getLastMessage(sessionId)?.id)

        repository.deleteIncognitoSessions()

        assertEquals(null, repository.getLastMessage(sessionId))
        assertEquals(emptyList<String>(), repository.getRecentMessages(sessionId, 10).map { it.id })
        assertEquals("", repository.getConversationDigest(sessionId).text)
    }

    @Test
    fun deletingOneIncognitoSessionClearsItsVolatileState() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        val message = ChatMessage(id = "private", role = MessageRole.USER, text = "private", timestamp = 1L)
        repository.insertMessage(sessionId, message)
        repository.saveConversationDigest(sessionId, "private summary", message)

        repository.deleteSession(ChatSession(id = sessionId, title = "Incognito", isIncognito = true))

        assertEquals(null, repository.getLastMessage(sessionId))
        assertEquals(emptyList<String>(), repository.getRecentMessages(sessionId, 10).map { it.id })
        assertEquals("", repository.getConversationDigest(sessionId).text)
    }

    @Test
    fun mediaReferenceLookupIncludesRamOnlyAttachments() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        repository.insertMessage(
            sessionId,
            ChatMessage(
                id = "media",
                role = MessageRole.USER,
                text = "",
                imageUri = "/files/media/media_photo.jpg",
                audioUri = "/files/media/media_audio.wav"
            )
        )

        assertEquals(
            setOf("/files/media/media_photo.jpg", "/files/media/media_audio.wav"),
            repository.getReferencedMediaPaths()
        )
    }

    @Test
    fun branchingIncognitoMessagesKeepsThemVolatileAndPreservesMediaReferences() = runBlocking {
        val repository = ChatRepository(incognitoDao())
        val originalMessage = ChatMessage(
            id = "original-media",
            role = MessageRole.USER,
            text = "Original attachment",
            imageUri = "/files/media/media_photo.jpg"
        )
        val branchedSession = ChatSession(
            id = "branched-incognito-session",
            title = "Branch",
            isIncognito = true
        )
        val copiedMessage = ChatMessage(
            id = "copied-media",
            role = MessageRole.USER,
            text = "Look at this",
            imageUri = "/files/media/media_photo.jpg"
        )

        repository.insertMessage(sessionId, originalMessage)
        repository.insertSessionWithMessages(branchedSession, listOf(copiedMessage))

        assertEquals(listOf(copiedMessage.id), repository.getAllMessages(branchedSession.id).map { it.id })
        assertTrue("Shared media stays referenced while either incognito session exists",
            "/files/media/media_photo.jpg" in repository.getReferencedMediaPaths())

        repository.deleteMessageById(branchedSession.id, copiedMessage.id)

        assertEquals(listOf(originalMessage.id), repository.getAllMessages(sessionId).map { it.id })
        assertTrue("Deleting a branch does not remove media still used by its parent",
            "/files/media/media_photo.jpg" in repository.getReferencedMediaPaths())
    }

    private fun incognitoDao(): ChatDao {
        val session = ChatSession(id = sessionId, title = "Incognito", isIncognito = true)
        return Proxy.newProxyInstance(
            ChatDao::class.java.classLoader,
            arrayOf(ChatDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getSessionById" -> session
                "getReferencedMediaPaths" -> emptyList<String>()
                "insertSession", "deleteIncognitoLtmFacts", "deleteIncognitoSessions", "deleteAllIncognitoData",
                "deleteLtmFactsForSession", "deleteSession" -> Unit
                else -> error("Unexpected DAO call in incognito repository test: ${method.name}")
            }
        } as ChatDao
    }
}
