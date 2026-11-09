package com.birkneo.Renai.data.repository

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.dao.ChatDao
import com.birkneo.Renai.data.entity.ChatMessageEntity
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.entity.LtmFactEntity
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRepositoryIncognitoTransitionTest {
    @Test
    fun transitionsMoveTranscriptMemoryAndDigestBetweenRoomAndVolatileState() = runBlocking {
        val sessionId = "session"
        val originalMessage = ChatMessage(
            id = "message",
            role = MessageRole.USER,
            text = "Keep this transcript",
            imageUri = "/files/media/media_photo.jpg",
            timestamp = 10L
        )
        val fact = LtmFactEntity.fromTaggedLine(
            sessionId = sessionId,
            taggedLine = "[PREF] Keep the current layout",
            now = 8L,
            embedding = FloatArray(0)
        )
        val fakeDao = TransitionDao(
            session = ChatSession(
                id = sessionId,
                title = "Existing chat",
                longTermMemory = fact.toTaggedLine(),
                isIncognito = false,
                conversationDigest = "Earlier continuity",
                conversationDigestThroughTimestamp = 5L,
                conversationDigestThroughMessageId = "old-message"
            ),
            messages = mutableListOf(originalMessage.toEntity(sessionId)),
            facts = mutableListOf(fact)
        )
        val repository = ChatRepository(fakeDao.asChatDao())

        repository.updateSessionIncognito(sessionId, true)

        assertTrue(fakeDao.session.isIncognito)
        assertTrue(fakeDao.messages.isEmpty())
        assertTrue(fakeDao.facts.isEmpty())
        assertNull(fakeDao.session.longTermMemory)
        assertNull(fakeDao.session.conversationDigest)
        assertEquals(originalMessage.text, repository.getRecentMessages(sessionId, 10).single().text)
        assertEquals("Earlier continuity", repository.getConversationDigest(sessionId).text)
        assertEquals(listOf(fact.id), repository.getActiveLtmFacts(sessionId).map { it.id })
        assertEquals(setOf(originalMessage.imageUri), repository.getReferencedMediaPaths())

        repository.updateSessionIncognito(sessionId, false)

        assertFalse(fakeDao.session.isIncognito)
        assertEquals(listOf(originalMessage.id), fakeDao.messages.map { it.id })
        assertEquals(listOf(fact.id), fakeDao.facts.map { it.id })
        assertEquals(originalMessage.text, repository.getRecentMessages(sessionId, 10).single().text)
        assertEquals("Earlier continuity", repository.getConversationDigest(sessionId).text)
        assertEquals(listOf(fact.id), repository.getActiveLtmFacts(sessionId).map { it.id })
        assertEquals(setOf(originalMessage.imageUri), repository.getReferencedMediaPaths())
    }

    @Test
    fun startupPurgeRemovesLegacyIncognitoRowsStillStoredInRoom() = runBlocking {
        val sessionId = "legacy-incognito"
        val staleMessage = ChatMessage(
            id = "stale",
            role = MessageRole.USER,
            text = "Old private transcript",
            timestamp = 1L
        ).toEntity(sessionId)
        val staleFact = LtmFactEntity.fromTaggedLine(
            sessionId = sessionId,
            taggedLine = "[FACT] Old private fact",
            now = 1L,
            embedding = FloatArray(0)
        )
        val fakeDao = TransitionDao(
            session = ChatSession(id = sessionId, title = "Legacy", isIncognito = true),
            messages = mutableListOf(staleMessage),
            facts = mutableListOf(staleFact)
        )
        val repository = ChatRepository(fakeDao.asChatDao())

        repository.deleteIncognitoSessions()

        assertTrue(fakeDao.messages.isEmpty())
        assertTrue(fakeDao.facts.isEmpty())
        assertNull(repository.getSessionById(sessionId))
        assertTrue(repository.getRecentMessages(sessionId, 10).isEmpty())
    }

    private class TransitionDao(
        var session: ChatSession,
        val messages: MutableList<ChatMessageEntity>,
        val facts: MutableList<LtmFactEntity>
    ) {
        var sessionDeleted = false

        fun asChatDao(): ChatDao = Proxy.newProxyInstance(
            ChatDao::class.java.classLoader,
            arrayOf(ChatDao::class.java)
        ) { _, method, arguments ->
            val args = arguments.orEmpty()
            when (method.name) {
                "getSessionById" -> session.takeIf { !sessionDeleted && it.id == args[0] as String }
                "getAllMessagesForSession" -> messages.filter { it.sessionId == args[0] as String }.toList()
                "getAllLtmFactsForSession" -> facts.filter { it.sessionId == args[0] as String }.toList()
                "getActiveLtmFacts" -> facts.filter { it.sessionId == args[0] as String && it.isActive() }
                "getRecentMessagesForSession" -> messages
                    .filter { it.sessionId == args[0] as String }
                    .sortedByDescending { it.timestamp }
                    .take(args[1] as Int)
                "getReferencedMediaPaths" -> messages.flatMap { message ->
                    listOfNotNull(message.imageUri, message.audioUri)
                }
                "moveSessionToIncognito" -> {
                    val sessionId = args[0] as String
                    messages.removeAll { it.sessionId == sessionId }
                    facts.removeAll { it.sessionId == sessionId }
                    session = session.copy(
                        isIncognito = true,
                        longTermMemory = null,
                        conversationDigest = null,
                        conversationDigestThroughTimestamp = 0L,
                        conversationDigestThroughMessageId = null
                    )
                    Unit
                }
                "restoreIncognitoSession" -> {
                    val sessionId = args[0] as String
                    @Suppress("UNCHECKED_CAST")
                    val restoredMessages = args[1] as List<ChatMessageEntity>
                    @Suppress("UNCHECKED_CAST")
                    val restoredFacts = args[2] as List<LtmFactEntity>
                    messages.removeAll { it.sessionId == sessionId }
                    messages.addAll(restoredMessages)
                    facts.removeAll { it.sessionId == sessionId }
                    facts.addAll(restoredFacts)
                    session = session.copy(
                        isIncognito = false,
                        longTermMemory = args[3] as String?,
                        conversationDigest = args[4] as String?,
                        conversationDigestThroughTimestamp = args[5] as Long,
                        conversationDigestThroughMessageId = args[6] as String?
                    )
                    Unit
                }
                "deleteAllIncognitoData" -> {
                    if (session.isIncognito) {
                        messages.removeAll { it.sessionId == session.id }
                        facts.removeAll { it.sessionId == session.id }
                        sessionDeleted = true
                    }
                    Unit
                }
                else -> error("Unexpected DAO call in transition test: ${method.name}")
            }
        } as ChatDao
    }

    private fun ChatMessage.toEntity(sessionId: String) = ChatMessageEntity(
        id = id,
        sessionId = sessionId,
        role = role,
        text = text,
        imageUri = imageUri,
        audioUri = audioUri,
        timestamp = timestamp
    )
}
