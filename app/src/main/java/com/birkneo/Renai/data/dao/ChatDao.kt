package com.birkneo.Renai.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.birkneo.Renai.data.entity.ChatMessageEntity
import com.birkneo.Renai.data.entity.ChatMessageSearchHit
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.entity.LtmFactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY timestamp DESC")
    fun getAllSessions(): Flow<List<ChatSession>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId")
    fun getSessionFlowById(sessionId: String): Flow<ChatSession?>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId")
    suspend fun getSessionById(sessionId: String): ChatSession?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSession)

    @Transaction
    suspend fun insertSessionWithMessages(session: ChatSession, messages: List<ChatMessageEntity>) {
        insertSession(session)
        if (messages.isNotEmpty()) insertMessages(messages)
    }

    @Delete
    suspend fun deleteSession(session: ChatSession)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteMessagesForSession(sessionId: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun getMessagesForSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    suspend fun getAllMessagesForSession(sessionId: String): List<ChatMessageEntity>

    @Query("""
        SELECT sessionId,
               id AS messageId,
               CASE
                   WHEN instr(lower(text), lower(:query)) > 0 THEN
                       substr(text, max(1, instr(lower(text), lower(:query)) - 48), 120)
                   WHEN instr(lower(ifnull(documentName, '')), lower(:query)) > 0 THEN documentName
                   ELSE substr(
                       ifnull(documentText, ''),
                       max(1, instr(lower(ifnull(documentText, '')), lower(:query)) - 48),
                       120
                   )
               END AS snippet,
               timestamp
        FROM chat_messages
        WHERE instr(lower(text), lower(:query)) > 0
           OR instr(lower(ifnull(documentName, '')), lower(:query)) > 0
           OR instr(lower(ifnull(documentText, '')), lower(:query)) > 0
        ORDER BY timestamp DESC
        LIMIT :limit
    """)
    fun searchMessageMatches(query: String, limit: Int): Flow<List<ChatMessageSearchHit>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessagesForSession(sessionId: String, limit: Int): List<ChatMessageEntity>

    @Query("""
        SELECT * FROM chat_messages
        WHERE sessionId = :sessionId
          AND (timestamp > :throughTimestamp OR (timestamp = :throughTimestamp AND id > :throughMessageId))
          AND id NOT IN (
              SELECT id FROM chat_messages WHERE sessionId = :sessionId
              ORDER BY timestamp DESC, id DESC LIMIT :keepRecentCount
          )
        ORDER BY timestamp ASC, id ASC
        LIMIT :batchSize
    """)
    suspend fun getMessagesForContextCompaction(
        sessionId: String,
        throughTimestamp: Long,
        throughMessageId: String,
        keepRecentCount: Int,
        batchSize: Int
    ): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<ChatMessageEntity>)

    @Query("UPDATE chat_sessions SET title = :newTitle WHERE id = :sessionId")
    suspend fun updateSessionTitle(sessionId: String, newTitle: String)

    @Query("UPDATE chat_sessions SET longTermMemory = :memory WHERE id = :sessionId")
    suspend fun updateSessionMemory(sessionId: String, memory: String?)

    @Query("UPDATE chat_sessions SET persona = :persona WHERE id = :sessionId")
    suspend fun updateSessionPersona(sessionId: String, persona: String?)

    @Query("UPDATE chat_sessions SET imageUri = :imageUri WHERE id = :sessionId")
    suspend fun updateSessionImage(sessionId: String, imageUri: String?): Int

    @Query("UPDATE chat_sessions SET backgroundUri = :backgroundUri WHERE id = :sessionId")
    suspend fun updateSessionBackground(sessionId: String, backgroundUri: String?): Int

    @Query("UPDATE chat_sessions SET isFavorite = :isFavorite WHERE id = :sessionId")
    suspend fun updateSessionFavorite(sessionId: String, isFavorite: Boolean)

    @Query("UPDATE chat_sessions SET isIncognito = :isIncognito WHERE id = :sessionId")
    suspend fun updateSessionIncognito(sessionId: String, isIncognito: Boolean)

    @Transaction
    suspend fun moveSessionToIncognito(sessionId: String) {
        deleteMessagesForSession(sessionId)
        deleteLtmFactsForSession(sessionId)
        updateSessionMemory(sessionId, null)
        updateConversationDigest(sessionId, null, 0L, null)
        updateSessionIncognito(sessionId, true)
    }

    @Transaction
    suspend fun restoreIncognitoSession(
        sessionId: String,
        messages: List<ChatMessageEntity>,
        facts: List<LtmFactEntity>,
        longTermMemory: String?,
        digest: String?,
        digestThroughTimestamp: Long,
        digestThroughMessageId: String?
    ) {
        if (messages.isNotEmpty()) insertMessages(messages)
        if (facts.isNotEmpty()) insertLtmFacts(facts)
        updateSessionMemory(sessionId, longTermMemory)
        updateConversationDigest(
            sessionId,
            digest,
            digestThroughTimestamp,
            digestThroughMessageId
        )
        updateSessionIncognito(sessionId, false)
    }

    @Query("UPDATE chat_sessions SET isReasoningMode = :enabled WHERE id = :sessionId")
    suspend fun updateSessionReasoning(sessionId: String, enabled: Boolean)

    @Query("""
        UPDATE chat_sessions
        SET conversationDigest = :digest,
            conversationDigestThroughTimestamp = :throughTimestamp,
            conversationDigestThroughMessageId = :throughMessageId
        WHERE id = :sessionId
    """)
    suspend fun updateConversationDigest(
        sessionId: String,
        digest: String?,
        throughTimestamp: Long,
        throughMessageId: String?
    )

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: String)

    @Query("UPDATE chat_messages SET text = :text WHERE id = :messageId")
    suspend fun updateMessageText(messageId: String, text: String)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND timestamp > :timestamp")
    suspend fun deleteMessagesAfter(sessionId: String, timestamp: Long)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastMessageForSession(sessionId: String): ChatMessageEntity?

    @Query("SELECT * FROM chat_messages WHERE id = :messageId LIMIT 1")
    suspend fun getMessageById(messageId: String): ChatMessageEntity?

    @Query("""
        SELECT imageUri FROM chat_messages WHERE imageUri IS NOT NULL
        UNION
        SELECT audioUri FROM chat_messages WHERE audioUri IS NOT NULL
        UNION
        SELECT imageUri FROM chat_sessions WHERE imageUri IS NOT NULL
        UNION
        SELECT backgroundUri FROM chat_sessions WHERE backgroundUri IS NOT NULL
    """)
    suspend fun getReferencedMediaPaths(): List<String>

    @Query("DELETE FROM chat_sessions WHERE isIncognito = 1")
    suspend fun deleteIncognitoSessions()

    @Query("DELETE FROM chat_messages WHERE sessionId IN (SELECT id FROM chat_sessions WHERE isIncognito = 1)")
    suspend fun deleteIncognitoMessages()

    @Transaction
    suspend fun deleteAllIncognitoData() {
        deleteIncognitoLtmFacts()
        deleteIncognitoMessages()
        deleteIncognitoSessions()
    }

    // =========================================================================
    // Discrete Relational LTM Fact Operations (`session_ltm_facts`)
    // =========================================================================

    @Query("SELECT * FROM session_ltm_facts WHERE sessionId = :sessionId AND invalidAt IS NULL ORDER BY validAt ASC, createdAt ASC")
    fun getActiveLtmFactsFlow(sessionId: String): Flow<List<LtmFactEntity>>

    @Query("SELECT * FROM session_ltm_facts WHERE sessionId = :sessionId AND invalidAt IS NULL ORDER BY validAt ASC, createdAt ASC")
    suspend fun getActiveLtmFacts(sessionId: String): List<LtmFactEntity>

    @Query("SELECT * FROM session_ltm_facts WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getAllLtmFactsForSession(sessionId: String): List<LtmFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLtmFact(fact: LtmFactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLtmFacts(facts: List<LtmFactEntity>)

    @Query("UPDATE session_ltm_facts SET invalidAt = :invalidAt, supersededById = :supersededById WHERE id = :factId")
    suspend fun invalidateLtmFact(factId: String, invalidAt: Long, supersededById: String? = null)

    @Query("UPDATE session_ltm_facts SET accessCount = accessCount + 1, lastAccessedAt = :accessedAt WHERE id IN (:factIds)")
    suspend fun recordLtmFactAccess(factIds: List<String>, accessedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM session_ltm_facts WHERE id = :factId")
    suspend fun deleteLtmFactById(factId: String)

    @Query("DELETE FROM session_ltm_facts WHERE sessionId = :sessionId")
    suspend fun deleteLtmFactsForSession(sessionId: String)

    @Query("DELETE FROM session_ltm_facts WHERE sessionId IN (SELECT id FROM chat_sessions WHERE isIncognito = 1)")
    suspend fun deleteIncognitoLtmFacts()
}
