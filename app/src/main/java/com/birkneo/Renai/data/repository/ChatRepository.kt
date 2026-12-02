package com.birkneo.Renai.data.repository

import com.birkneo.Renai.ai.LtmConsolidator
import com.birkneo.Renai.ai.ConversationContextCompactor
import com.birkneo.Renai.ai.ConversationContextDigest
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.dao.ChatDao
import com.birkneo.Renai.data.entity.ChatMessageEntity
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.entity.LtmFactEntity
import com.birkneo.Renai.data.search.ConversationSearchMatch
import com.birkneo.Renai.data.search.MessageSearchSnippet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatRepository(private val chatDao: ChatDao) {

    // Volatile memory for incognito sessions (RAM-only)
    private val _volatileMessages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    private val _volatileLtmFacts = MutableStateFlow<Map<String, List<LtmFactEntity>>>(emptyMap())
    private val _volatileConversationDigests = MutableStateFlow<Map<String, ConversationContextDigest>>(emptyMap())

    fun getMessagesForSession(sessionId: String): Flow<List<ChatMessage>> {
        return chatDao.getSessionFlowById(sessionId).flatMapLatest { session ->
            if (session?.isIncognito == true) {
                _volatileMessages.map { it[sessionId] ?: emptyList() }
            } else {
                chatDao.getMessagesForSession(sessionId).map { entities ->
                    entities.map { it.toDomain() }
                }
            }
        }
    }

    /**
     * Reactive stream of active discrete `LtmFactEntity` records for a session.
     * Transparently synthesizes fallback entities if a legacy session has `longTermMemory` text
     * before backfill completes.
     */
    fun getActiveLtmFactsFlow(sessionId: String): Flow<List<LtmFactEntity>> {
        return chatDao.getSessionFlowById(sessionId).flatMapLatest { session ->
            if (session?.isIncognito == true) {
                _volatileLtmFacts.map { map ->
                    (map[sessionId] ?: emptyList()).filter { it.isActive() }
                }
            } else {
                combine(
                    chatDao.getActiveLtmFactsFlow(sessionId),
                    chatDao.getSessionFlowById(sessionId)
                ) { dbFacts, currentSession ->
                    if (dbFacts.isNotEmpty()) {
                        dbFacts
                    } else {
                        val legacyText = currentSession?.longTermMemory
                        if (!legacyText.isNullOrBlank()) {
                            LtmConsolidator.splitIntoAtomicFragments(legacyText).mapIndexed { idx, line ->
                                LtmFactEntity.fromTaggedLine(
                                    sessionId = sessionId,
                                    taggedLine = line,
                                    now = (currentSession.timestamp) + idx
                                )
                            }
                        } else {
                            emptyList()
                        }
                    }
                }
            }
        }
    }

    /**
     * Fetches active discrete `LtmFactEntity` rows for a session, lazily backfilling `session_ltm_facts`
     * if the table is empty but the session still holds legacy `longTermMemory` text.
     */
    suspend fun getActiveLtmFacts(
        sessionId: String,
        embedder: ((String) -> FloatArray)? = null
    ): List<LtmFactEntity> {
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            return (_volatileLtmFacts.value[sessionId] ?: emptyList()).filter { it.isActive() }
        }

        val dbFacts = chatDao.getActiveLtmFacts(sessionId)
        if (dbFacts.isNotEmpty()) {
            return dbFacts
        }

        val legacyText = session?.longTermMemory
        if (!legacyText.isNullOrBlank()) {
            val now = System.currentTimeMillis()
            val backfilled = LtmConsolidator.splitIntoAtomicFragments(legacyText, embedder).mapIndexed { idx, line ->
                val vec = embedder?.invoke(line) ?: FloatArray(0)
                LtmFactEntity.fromTaggedLine(
                    sessionId = sessionId,
                    taggedLine = line,
                    now = now + idx,
                    embedding = vec
                )
            }
            if (backfilled.isNotEmpty()) {
                chatDao.insertLtmFacts(backfilled)
            }
            return backfilled
        }
        return emptyList()
    }

    /**
     * Executes semantic `ADD` / `UPDATE` / `DELETE` / `NOOP` reconciliation against the session's
     * discrete `LtmFactEntity` table and persists both active and bi-temporally invalidated records.
     */
    suspend fun reconcileAndSaveSessionLtm(
        sessionId: String,
        rawModelOutput: String,
        embedder: ((String) -> FloatArray)? = null
    ): LtmConsolidator.ReconciliationResult {
        val session = chatDao.getSessionById(sessionId)
        val existingActive = getActiveLtmFacts(sessionId, embedder)
        val result = LtmConsolidator.reconcileFactEntities(
            sessionId = sessionId,
            existingActiveFacts = existingActive,
            rawModelOutput = rawModelOutput,
            embedder = embedder
        )

        if (session?.isIncognito == true) {
            _volatileLtmFacts.update { current ->
                val priorInvalidated = (current[sessionId] ?: emptyList()).filterNot { it.isActive() }
                current + (sessionId to (priorInvalidated + result.invalidatedFacts + result.activeFacts))
            }
        } else {
            val toUpsert = result.invalidatedFacts + result.activeFacts
            if (toUpsert.isNotEmpty()) {
                chatDao.insertLtmFacts(toUpsert)
            }
            val formatted = result.toFormattedMemoryString().ifBlank { null }
            chatDao.updateSessionMemory(sessionId, formatted)
        }
        return result
    }

    suspend fun recordLtmFactAccess(sessionId: String, factIds: List<String>) {
        if (factIds.isEmpty()) return
        val session = chatDao.getSessionById(sessionId)
        val now = System.currentTimeMillis()
        if (session?.isIncognito == true) {
            val idSet = factIds.toSet()
            _volatileLtmFacts.update { current ->
                val list = current[sessionId] ?: return@update current
                val updated = list.map { f ->
                    if (f.id in idSet) f.copy(accessCount = f.accessCount + 1, lastAccessedAt = now) else f
                }
                current + (sessionId to updated)
            }
        } else {
            chatDao.recordLtmFactAccess(factIds, now)
        }
    }

    suspend fun insertMessage(sessionId: String, message: ChatMessage) {
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            _volatileMessages.update { current ->
                val list = current[sessionId] ?: emptyList()
                current + (sessionId to (list + message))
            }
        } else {
            chatDao.insertMessage(message.toEntity(sessionId))
        }
    }

    suspend fun insertSessionWithMessages(session: ChatSession, messages: List<ChatMessage>) {
        if (session.isIncognito) {
            _volatileMessages.update { it + (session.id to messages) }
            try {
                chatDao.insertSession(session)
            } catch (error: Throwable) {
                // Publish media references before the suspending session insert so cleanup
                // cannot collect files shared by this still-being-created incognito copy.
                _volatileMessages.update { it - session.id }
                throw error
            }
        } else {
            chatDao.insertSessionWithMessages(
                session,
                messages.map { it.toEntity(session.id) }
            )
        }
    }

    suspend fun deleteMessageById(sessionId: String, messageId: String) {
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            val messages = _volatileMessages.value[sessionId].orEmpty()
            val target = messages.firstOrNull { it.id == messageId } ?: return
            if (ConversationContextCompactor.isIncludedInDigest(target, getConversationDigest(sessionId))) {
                clearConversationDigest(sessionId)
            }
            _volatileMessages.update { current ->
                val list = current[sessionId] ?: emptyList()
                current + (sessionId to list.filter { it.id != messageId })
            }
        } else {
            val target = chatDao.getMessageById(messageId)?.takeIf { it.sessionId == sessionId }?.toDomain() ?: return
            if (ConversationContextCompactor.isIncludedInDigest(target, getConversationDigest(sessionId))) {
                clearConversationDigest(sessionId)
            }
            chatDao.deleteMessageById(messageId)
        }
    }

    suspend fun clearMessagesForSession(sessionId: String) {
        clearConversationDigest(sessionId)
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            _volatileMessages.update { it - sessionId }
            _volatileLtmFacts.update { it - sessionId }
        } else {
            chatDao.deleteMessagesForSession(sessionId)
        }
    }

    suspend fun getRecentMessages(sessionId: String, limit: Int): List<ChatMessage> {
        val session = chatDao.getSessionById(sessionId)
        return if (session?.isIncognito == true) {
            _volatileMessages.value[sessionId]?.takeLast(limit) ?: emptyList()
        } else {
            chatDao.getRecentMessagesForSession(sessionId, limit).reversed().map { it.toDomain() }
        }
    }

    suspend fun getAllMessages(sessionId: String): List<ChatMessage> {
        val session = chatDao.getSessionById(sessionId) ?: return emptyList()
        return if (session.isIncognito) {
            _volatileMessages.value[sessionId].orEmpty()
        } else {
            chatDao.getAllMessagesForSession(sessionId).map { it.toDomain() }
        }
    }

    fun getMessageSearchMatches(query: String, limit: Int = 500): Flow<Map<String, ConversationSearchMatch>> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.length < 2) return flowOf(emptyMap())

        return combine(chatDao.searchMessageMatches(normalizedQuery, limit), _volatileMessages) { dbHits, volatile ->
            val matches = LinkedHashMap<String, ConversationSearchMatch>()
            dbHits.forEach { hit ->
                if (hit.sessionId !in matches) {
                    matches[hit.sessionId] = ConversationSearchMatch(
                        messageId = hit.messageId,
                        snippet = MessageSearchSnippet.fromDatabaseSnippet(hit.snippet)
                    )
                }
            }
            volatile.forEach { (sessionId, messages) ->
                if (sessionId !in matches) {
                    val match = messages.asReversed().firstNotNullOfOrNull { message ->
                        val snippet = MessageSearchSnippet.excerpt(message.text, normalizedQuery)
                            ?: message.documentName?.let { MessageSearchSnippet.excerpt(it, normalizedQuery) }
                            ?: message.documentText?.let { MessageSearchSnippet.excerpt(it, normalizedQuery) }
                        snippet?.let { ConversationSearchMatch(message.id, it) }
                    }
                    if (match != null) matches[sessionId] = match
                }
            }
            matches
        }
    }

    suspend fun getConversationDigest(sessionId: String): ConversationContextDigest {
        val session = chatDao.getSessionById(sessionId) ?: return ConversationContextDigest()
        if (session.isIncognito) {
            return _volatileConversationDigests.value[sessionId] ?: ConversationContextDigest()
        }
        return ConversationContextDigest(
            text = session.conversationDigest.orEmpty(),
            throughTimestamp = session.conversationDigestThroughTimestamp,
            throughMessageId = session.conversationDigestThroughMessageId.orEmpty()
        )
    }

    suspend fun getMessagesForContextCompaction(
        sessionId: String,
        digest: ConversationContextDigest
    ): List<ChatMessage> {
        val session = chatDao.getSessionById(sessionId) ?: return emptyList()
        if (session.isIncognito) {
            return ConversationContextCompactor.selectMessagesToCompact(
                chronologicalMessages = _volatileMessages.value[sessionId].orEmpty(),
                digest = digest
            )
        }
        return chatDao.getMessagesForContextCompaction(
            sessionId = sessionId,
            throughTimestamp = digest.throughTimestamp,
            throughMessageId = digest.throughMessageId,
            keepRecentCount = ConversationContextCompactor.RECENT_MESSAGES_TO_KEEP,
            batchSize = ConversationContextCompactor.COMPACTION_BATCH_SIZE
        ).map { it.toDomain() }
    }

    suspend fun saveConversationDigest(
        sessionId: String,
        text: String,
        throughMessage: ChatMessage,
        maxCharacters: Int = ConversationContextCompactor.MAX_DIGEST_CHARS
    ) {
        val session = chatDao.getSessionById(sessionId) ?: return
        val digest = ConversationContextDigest(
            text = text.take(maxCharacters.coerceIn(1, ConversationContextCompactor.MAX_DIGEST_CHARS)),
            throughTimestamp = throughMessage.timestamp,
            throughMessageId = throughMessage.id
        )
        if (session.isIncognito) {
            _volatileConversationDigests.update { it + (sessionId to digest) }
        } else {
            chatDao.updateConversationDigest(
                sessionId = sessionId,
                digest = digest.text,
                throughTimestamp = digest.throughTimestamp,
                throughMessageId = digest.throughMessageId
            )
        }
    }

    suspend fun clearConversationDigest(sessionId: String) {
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            _volatileConversationDigests.update { it - sessionId }
        } else if (session != null) {
            chatDao.updateConversationDigest(sessionId, null, 0L, null)
        }
    }

    suspend fun updateSessionIncognito(id: String, incognito: Boolean) {
        val session = chatDao.getSessionById(id) ?: return
        if (session.isIncognito == incognito) return
        if (incognito) {
            moveRegularSessionToIncognito(session)
        } else {
            restoreIncognitoSession(id)
        }
    }

    private suspend fun moveRegularSessionToIncognito(session: ChatSession) {
        val sessionId = session.id
        val messages = chatDao.getAllMessagesForSession(sessionId).map { it.toDomain() }
        // Backfill legacy memory before moving the session's fact rows into RAM.
        getActiveLtmFacts(sessionId)
        val facts = chatDao.getAllLtmFactsForSession(sessionId)
        val digest = ConversationContextDigest(
            text = session.conversationDigest.orEmpty(),
            throughTimestamp = session.conversationDigestThroughTimestamp,
            throughMessageId = session.conversationDigestThroughMessageId.orEmpty()
        )

        _volatileMessages.update { it + (sessionId to messages) }
        if (facts.isEmpty()) {
            _volatileLtmFacts.update { it - sessionId }
        } else {
            _volatileLtmFacts.update { it + (sessionId to facts) }
        }
        if (digest.text.isBlank()) {
            _volatileConversationDigests.update { it - sessionId }
        } else {
            _volatileConversationDigests.update { it + (sessionId to digest) }
        }

        try {
            chatDao.moveSessionToIncognito(sessionId)
        } catch (error: Exception) {
            _volatileMessages.update { it - sessionId }
            _volatileLtmFacts.update { it - sessionId }
            _volatileConversationDigests.update { it - sessionId }
            throw error
        }
    }

    private suspend fun restoreIncognitoSession(sessionId: String) {
        val messages = _volatileMessages.value[sessionId].orEmpty()
        val facts = _volatileLtmFacts.value[sessionId].orEmpty()
        val digest = _volatileConversationDigests.value[sessionId] ?: ConversationContextDigest()
        val activeSummary = facts.filter { it.isActive() }
            .joinToString("\n") { it.toTaggedLine() }
            .ifBlank { null }

        chatDao.restoreIncognitoSession(
            sessionId = sessionId,
            messages = messages.map { it.toEntity(sessionId) },
            facts = facts,
            longTermMemory = activeSummary,
            digest = digest.text.ifBlank { null },
            digestThroughTimestamp = digest.throughTimestamp,
            digestThroughMessageId = digest.throughMessageId.ifBlank { null }
        )
        _volatileMessages.update { it - sessionId }
        _volatileLtmFacts.update { it - sessionId }
        _volatileConversationDigests.update { it - sessionId }
    }

    // Proxy methods for DAO
    fun getAllSessionsFlow() = chatDao.getAllSessions()
    suspend fun getSessionById(id: String) = chatDao.getSessionById(id)
    suspend fun getReferencedMediaPaths(): Set<String> = buildSet {
        addAll(chatDao.getReferencedMediaPaths())
        _volatileMessages.value.values.flatten().forEach { message ->
            message.imageUri?.let(::add)
            message.audioUri?.let(::add)
        }
    }
    fun getSessionFlowById(id: String) = chatDao.getSessionFlowById(id)
    suspend fun insertSession(session: ChatSession) = chatDao.insertSession(session)
    suspend fun deleteSession(session: ChatSession) {
        try {
            chatDao.deleteLtmFactsForSession(session.id)
            chatDao.deleteSession(session)
        } finally {
            _volatileMessages.update { it - session.id }
            _volatileLtmFacts.update { it - session.id }
            _volatileConversationDigests.update { it - session.id }
        }
    }
    suspend fun updateSessionTitle(id: String, title: String) = chatDao.updateSessionTitle(id, title)

    suspend fun updateSessionMemory(
        id: String,
        memory: String?,
        embedder: ((String) -> FloatArray)? = null
    ) {
        val session = chatDao.getSessionById(id)
        if (memory.isNullOrBlank()) {
            if (session?.isIncognito == true) {
                _volatileLtmFacts.update { it - id }
            } else {
                chatDao.deleteLtmFactsForSession(id)
                chatDao.updateSessionMemory(id, null)
            }
            return
        }

        val fragments = LtmConsolidator.splitIntoAtomicFragments(memory, embedder)
        val now = System.currentTimeMillis()
        val existingActive = getActiveLtmFacts(id, embedder)
        val existingByLine = existingActive.associateBy { it.toTaggedLine() }

        val newActiveEntities = fragments.mapIndexed { idx, line ->
            val existing = existingByLine[line]
            if (existing != null) {
                existing
            } else {
                val vec = embedder?.invoke(line) ?: FloatArray(0)
                LtmFactEntity.fromTaggedLine(
                    sessionId = id,
                    taggedLine = line,
                    now = now + idx,
                    embedding = vec
                )
            }
        }

        val keptIds = newActiveEntities.map { it.id }.toSet()
        val invalidated = existingActive.filterNot { it.id in keptIds }.map {
            it.copy(invalidAt = now)
        }

        val normalizedSummary = newActiveEntities.joinToString("\n") { it.toTaggedLine() }.ifBlank { null }

        if (session?.isIncognito == true) {
            _volatileLtmFacts.update { current ->
                current + (id to (invalidated + newActiveEntities))
            }
        } else {
            val toUpsert = invalidated + newActiveEntities
            if (toUpsert.isNotEmpty()) {
                chatDao.insertLtmFacts(toUpsert)
            }
            chatDao.updateSessionMemory(id, normalizedSummary)
        }
    }

    suspend fun updateSessionFavorite(id: String, favorite: Boolean) = chatDao.updateSessionFavorite(id, favorite)
    suspend fun updateSessionImage(id: String, imageUri: String?): Int = chatDao.updateSessionImage(id, imageUri)
    suspend fun updateSessionBackground(id: String, backgroundUri: String?): Int = chatDao.updateSessionBackground(id, backgroundUri)
    suspend fun updateSessionPersona(id: String, persona: String?) = chatDao.updateSessionPersona(id, persona)
    suspend fun updateSessionReasoning(id: String, enabled: Boolean) = chatDao.updateSessionReasoning(id, enabled)
    suspend fun deleteIncognitoSessions() {
        try {
            chatDao.deleteAllIncognitoData()
        } finally {
            nukeVolatileMessages()
        }
    }

    fun nukeVolatileMessages() {
        _volatileMessages.update { emptyMap() }
        _volatileLtmFacts.update { emptyMap() }
        _volatileConversationDigests.update { emptyMap() }
        com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
            subsystem = "db",
            name = "incognito_nuked",
            message = "Cleared volatile incognito RAM store"
        )
    }

    internal fun getVolatileDebugSnapshot(): Map<String, String> = mapOf(
        "volatileMessageSessions" to _volatileMessages.value.size.toString(),
        "volatileMessageCount" to _volatileMessages.value.values.sumOf { it.size }.toString(),
        "volatileLtmSessions" to _volatileLtmFacts.value.size.toString(),
        "volatileLtmFactCount" to _volatileLtmFacts.value.values.sumOf { it.size }.toString(),
        "volatileDigestSessions" to _volatileConversationDigests.value.size.toString()
    )

    suspend fun getLastMessage(sessionId: String): ChatMessage? {
        val session = chatDao.getSessionById(sessionId)
        return if (session?.isIncognito == true) {
            _volatileMessages.value[sessionId]?.lastOrNull()
        } else {
            chatDao.getLastMessageForSession(sessionId)?.toDomain()
        }
    }

    suspend fun getMessageById(sessionId: String, messageId: String): ChatMessage? {
        val session = chatDao.getSessionById(sessionId)
        return if (session?.isIncognito == true) {
            _volatileMessages.value[sessionId]?.firstOrNull { it.id == messageId }
        } else {
            chatDao.getMessageById(messageId)
                ?.takeIf { it.sessionId == sessionId }
                ?.toDomain()
        }
    }
    suspend fun deleteMessagesAfter(sessionId: String, timestamp: Long) {
        clearConversationDigest(sessionId)
        chatDao.deleteMessagesAfter(sessionId, timestamp)
    }

    suspend fun updateMessageText(sessionId: String, messageId: String, text: String) {
        val session = chatDao.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            val messages = _volatileMessages.value[sessionId].orEmpty()
            val target = messages.firstOrNull { it.id == messageId } ?: return
            if (ConversationContextCompactor.isIncludedInDigest(target, getConversationDigest(sessionId))) {
                clearConversationDigest(sessionId)
            }
            _volatileMessages.update { current ->
                val list = current[sessionId] ?: emptyList()
                current + (sessionId to list.map { message ->
                    if (message.id == messageId) message.copy(text = text) else message
                })
            }
        } else {
            val target = chatDao.getMessageById(messageId)?.takeIf { it.sessionId == sessionId } ?: return
            if (ConversationContextCompactor.isIncludedInDigest(target.toDomain(), getConversationDigest(sessionId))) {
                clearConversationDigest(sessionId)
            }
            chatDao.updateMessageText(messageId, text)
        }
    }

    private fun ChatMessageEntity.toDomain() = ChatMessage(
        id = id,
        role = role,
        text = text,
        imageUri = imageUri,
        audioUri = audioUri,
        documentName = documentName,
        documentText = documentText,
        timestamp = timestamp,
        isStreaming = false
    )

    private fun ChatMessage.toEntity(sessionId: String) = ChatMessageEntity(
        id = id,
        sessionId = sessionId,
        role = role,
        text = text,
        imageUri = imageUri,
        audioUri = audioUri,
        documentName = documentName,
        documentText = documentText,
        timestamp = timestamp
    )
}
