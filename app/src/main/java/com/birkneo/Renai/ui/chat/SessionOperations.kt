package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ConversationContextCompactor
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.entity.ChatSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import com.birkneo.Renai.util.MediaPersistenceException
import com.birkneo.Renai.util.MediaPersistenceManager

private val branchingMessageIds = ConcurrentHashMap.newKeySet<String>()
private val sessionMediaUpdateLocks = ConcurrentHashMap<String, Mutex>()

fun ChatViewModel.selectSession(sessionId: String) {
    if (currentSessionId == sessionId) return
    val selectionGeneration = sessionSelectionGeneration.incrementAndGet()
    stopGeneration()
    stopSpeaking()
    clearPendingAttachments()
    currentSessionId = sessionId
    _currentSessionIdFlow.value = sessionId
    inferenceSessionId = null
    messageCollectionJob?.cancel()
    messageCollectionJob = viewModelScope.launch {
        modelOperationMutex.withLock {
            if (sessionSelectionGeneration.get() != selectionGeneration ||
                currentSessionId != sessionId ||
                _modelStatus.value !is com.birkneo.Renai.ai.ModelStatus.Ready
            ) return@withLock
            gemmaInference.loadMutex.withLock {
                engineMutex.withLock {
                    if (sessionSelectionGeneration.get() == selectionGeneration &&
                        currentSessionId == sessionId &&
                        _modelStatus.value is com.birkneo.Renai.ai.ModelStatus.Ready
                    ) {
                        prepareInferenceForSession(sessionId)
                    }
                }
            }
        }
    }
}

fun ChatViewModel.createNewSession(
    title: String = "New Chat",
    isIncognito: Boolean = false,
    sessionId: String = UUID.randomUUID().toString(),
    onCreated: (String) -> Unit
) {
    viewModelScope.launch {
        val session = ChatSession(id = sessionId, title = title, isIncognito = isIncognito)
        repository.insertSession(session)
        onCreated(session.id)
    }
}

fun ChatViewModel.deleteSession(session: ChatSession) {
    viewModelScope.launch {
        val currentSession = repository.getSessionById(session.id) ?: session
        clearMessagesAndMediaForSession(currentSession.id)
        repository.deleteSession(currentSession)
        deleteUnreferencedMediaPaths(listOf(currentSession.imageUri, currentSession.backgroundUri))
        if (currentSessionId == session.id) {
            currentSessionId = null
            _currentSessionIdFlow.value = null
        }
    }
}

fun ChatViewModel.toggleFavorite(sessionId: String, isFavorite: Boolean) {
    viewModelScope.launch {
        repository.updateSessionFavorite(sessionId, isFavorite)
    }
}

fun ChatViewModel.updateSessionImage(
    sessionId: String,
    imageUri: String?,
    onError: (String) -> Unit = {}
) = updateSessionMedia(sessionId, imageUri, isBackground = false, onError = onError)

fun ChatViewModel.updateSessionBackground(
    sessionId: String,
    backgroundUri: String?,
    onError: (String) -> Unit = {}
) = updateSessionMedia(sessionId, backgroundUri, isBackground = true, onError = onError)

private fun ChatViewModel.updateSessionMedia(
    sessionId: String,
    sourceUri: String?,
    isBackground: Boolean,
    onError: (String) -> Unit
) {
    val lockKey = "$sessionId:${if (isBackground) "background" else "image"}"
    val updateLock = sessionMediaUpdateLocks.computeIfAbsent(lockKey) { Mutex() }
    viewModelScope.launch {
        updateLock.withLock {
            var persistedPath: String? = null
            try {
                val session = repository.getSessionById(sessionId) ?: return@withLock
                persistedPath = sourceUri?.let {
                    withContext(Dispatchers.IO) {
                        MediaPersistenceManager.persistMedia(getApplication(), it)
                    }
                }
                val previousPath = if (isBackground) session.backgroundUri else session.imageUri
                val updatedRows = if (isBackground) {
                    repository.updateSessionBackground(sessionId, persistedPath)
                } else {
                    repository.updateSessionImage(sessionId, persistedPath)
                }
                if (updatedRows == 0) throw IllegalStateException("This chat no longer exists.")
                deleteUnreferencedMediaPaths(listOf(previousPath))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                persistedPath?.let { deleteUnreferencedMediaPaths(listOf(it)) }
                android.util.Log.w("SessionOperations", "Unable to save session appearance media", error)
                onError(
                    (error as? MediaPersistenceException)?.message
                        ?: "Could not update this chat image. Please try again."
                )
            }
        }
    }
}

fun ChatViewModel.duplicateSession(sessionId: String) {
    viewModelScope.launch {
        val session = repository.getSessionById(sessionId) ?: return@launch
        val sourceMessages = repository.getAllMessages(sessionId).sortedWith(compareBy<ChatMessage>({ it.timestamp }, { it.id }))
        val sourceDigest = repository.getConversationDigest(sessionId)
        var previousCopiedTimestamp = Long.MIN_VALUE
        val copiedMessages = sourceMessages.map { message ->
            val copiedTimestamp = maxOf(message.timestamp, previousCopiedTimestamp + 1L)
            previousCopiedTimestamp = copiedTimestamp
            message.copy(id = UUID.randomUUID().toString(), timestamp = copiedTimestamp)
        }
        val newSession = session.copy(
            id = UUID.randomUUID().toString(),
            title = "${session.title} (Copy)",
            timestamp = System.currentTimeMillis(),
            isFavorite = false,
            conversationDigest = null,
            conversationDigestThroughTimestamp = 0L,
            conversationDigestThroughMessageId = null
        )
        // Commit the duplicate transcript in one repository transaction so media cleanup
        // cannot observe a partially copied chat and delete attachments not inserted yet.
        repository.insertSessionWithMessages(newSession, copiedMessages)

        val copiedDigest = ConversationContextCompactor.rebaseDigestForCopiedMessages(
            digest = sourceDigest,
            originalMessages = sourceMessages,
            copiedMessages = copiedMessages
        )
        if (copiedDigest.text.isNotBlank()) {
            copiedMessages.firstOrNull { it.id == copiedDigest.throughMessageId }?.let {
                repository.saveConversationDigest(newSession.id, copiedDigest.text, it)
            }
        }

        val activeFacts = repository.getActiveLtmFacts(sessionId)
        if (activeFacts.isNotEmpty()) {
            val formatted = activeFacts.joinToString("\n") { it.toTaggedLine() }
            repository.updateSessionMemory(newSession.id, formatted)
        }
    }
}

internal fun branchMessagesThroughTarget(
    messages: List<ChatMessage>,
    targetMessageId: String,
    idFactory: () -> String = { UUID.randomUUID().toString() }
): List<ChatMessage>? {
    val chronological = messages.sortedWith(compareBy<ChatMessage>({ it.timestamp }, { it.id }))
    val targetIndex = chronological.indexOfFirst { it.id == targetMessageId }
    if (targetIndex < 0) return null

    var previousTimestamp = Long.MIN_VALUE
    return chronological.take(targetIndex + 1).map { message ->
        val copiedTimestamp = maxOf(message.timestamp, previousTimestamp + 1L)
        previousTimestamp = copiedTimestamp
        message.copy(id = idFactory(), timestamp = copiedTimestamp)
    }
}

internal fun branchResponseMessageId(messages: List<ChatMessage>): String? =
    messages.lastOrNull()
        ?.takeIf { it.role == com.birkneo.Renai.data.MessageRole.USER }
        ?.id

private val branchResponseRequests = ConcurrentHashMap.newKeySet<String>()

fun ChatViewModel.respondToBranchedUserMessage(sessionId: String, messageId: String) {
    if (currentSessionId != sessionId || isGenerating.value || _isSendingMessage.value ||
        _modelStatus.value !is com.birkneo.Renai.ai.ModelStatus.Ready
    ) return
    val requestKey = "$sessionId:$messageId"
    if (!branchResponseRequests.add(requestKey)) return

    viewModelScope.launch {
        try {
            messageCollectionJob?.join()
            if (currentSessionId != sessionId || isGenerating.value || _isSendingMessage.value ||
                _modelStatus.value !is com.birkneo.Renai.ai.ModelStatus.Ready
            ) return@launch

            val lastMessage = repository.getLastMessage(sessionId)
            if (lastMessage?.id != messageId || lastMessage.role != com.birkneo.Renai.data.MessageRole.USER) {
                return@launch
            }
            inferenceSessionId = null
            retriggerInference(
                lastMessage.text,
                lastMessage.imageUri,
                lastMessage.audioUri,
                lastMessage.id,
                lastMessage.documentName,
                lastMessage.documentText
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _messageSendError.value = error.message ?: "Could not generate a response for this branch."
            android.util.Log.e("SessionOperations", "Unable to continue branched conversation $sessionId", error)
        } finally {
            branchResponseRequests.remove(requestKey)
        }
    }
}

fun ChatViewModel.branchConversationAt(
    sessionId: String,
    messageId: String,
    onCreated: (String, String?) -> Unit
) {
    if (currentSessionId == sessionId && (isGenerating.value || _isSendingMessage.value)) return
    if (!branchingMessageIds.add(messageId)) return
    _messageSendError.value = null

    viewModelScope.launch {
        try {
            val sourceSession = repository.getSessionById(sessionId)
                ?: throw IllegalStateException("This conversation is no longer available.")
            val branchMessages = branchMessagesThroughTarget(
                repository.getAllMessages(sessionId),
                messageId
            ) ?: throw IllegalStateException("That message is no longer available to branch from.")
            val responseMessageId = branchResponseMessageId(branchMessages)
            val branchedSession = sourceSession.copy(
                id = UUID.randomUUID().toString(),
                title = "${sourceSession.title} (Branch)".take(80),
                longTermMemory = null,
                timestamp = System.currentTimeMillis(),
                isFavorite = false,
                conversationDigest = null,
                conversationDigestThroughTimestamp = 0L,
                conversationDigestThroughMessageId = null
            )

            repository.insertSessionWithMessages(branchedSession, branchMessages)
            onCreated(branchedSession.id, responseMessageId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _messageSendError.value = error.message ?: "Could not branch this conversation."
            android.util.Log.e("SessionOperations", "Unable to branch conversation $sessionId", error)
        } finally {
            branchingMessageIds.remove(messageId)
        }
    }
}

fun ChatViewModel.updateSessionTitle(sessionId: String, title: String) {
    viewModelScope.launch {
        repository.updateSessionTitle(sessionId, title)
    }
}

fun ChatViewModel.toggleIncognito(sessionId: String, isIncognito: Boolean) {
    viewModelScope.launch {
        repository.updateSessionIncognito(sessionId, isIncognito)
        if (currentSessionId == sessionId) {
            inferenceSessionId = null
        }
    }
}

fun ChatViewModel.updateSessionReasoning(sessionId: String, enabled: Boolean) {
    viewModelScope.launch {
        repository.updateSessionReasoning(sessionId, enabled)
        if (currentSessionId == sessionId) {
            inferenceSessionId = null
        }
    }
}

fun ChatViewModel.getSessionFlow(sessionId: String): Flow<ChatSession?> {
    return repository.getSessionFlowById(sessionId)
}

fun ChatViewModel.getActiveLtmFactsFlow(sessionId: String): Flow<List<com.birkneo.Renai.data.entity.LtmFactEntity>> {
    return repository.getActiveLtmFactsFlow(sessionId)
}

suspend fun ChatViewModel.getFullChatText(sessionId: String): String {
    val messagesList = repository.getAllMessages(sessionId)
    return messagesList.joinToString("\n\n") { "${it.role}: ${it.text}" }
}

suspend fun ChatViewModel.getSessionMarkdown(sessionId: String): String {
    val session = repository.getSessionById(sessionId) ?: return ""
    return ConversationExportFormatter.toMarkdown(session, repository.getAllMessages(sessionId))
}

suspend fun ChatViewModel.getSessionMessagesForExport(sessionId: String): List<ChatMessage> =
    repository.getAllMessages(sessionId)

fun ChatViewModel.updateSessionPersona(sessionId: String, persona: String?) {
    viewModelScope.launch {
        repository.updateSessionPersona(sessionId, persona)
        if (currentSessionId == sessionId) {
            inferenceSessionId = null
        }
    }
}

fun ChatViewModel.updateSessionMemory(sessionId: String, memory: String?) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        embeddingInference.ensureLoaded()
        val normalized = if (memory.isNullOrBlank()) {
            null
        } else {
            com.birkneo.Renai.ai.LtmConsolidator.splitIntoAtomicFragments(
                memory,
                embeddingInference::embedDocumentForLtm
            ).joinToString("\n").ifEmpty { memory.trim() }
        }
        repository.updateSessionMemory(sessionId, normalized, embeddingInference::embedDocumentForLtm)
    }
}

fun ChatViewModel.closeSession(expectedSessionId: String? = null) {
    val sessionId = currentSessionId ?: return
    if (expectedSessionId != null && sessionId != expectedSessionId) return
    discardActiveRecording()
    clearMessageNavigationForSession(sessionId)
    val closeGeneration = sessionSelectionGeneration.incrementAndGet()
    stopGeneration()
    stopSpeaking()
    clearPendingAttachments()
    messageCollectionJob?.cancel()
    currentSessionId = null
    _currentSessionIdFlow.value = null
    inferenceSessionId = null

    viewModelScope.launch {
        val session = repository.getSessionById(sessionId)
        if (session?.isIncognito == true) {
            clearMessagesAndMediaForSession(sessionId)
            repository.deleteSession(session)
            deleteUnreferencedMediaPaths(listOf(session.imageUri, session.backgroundUri))
        }
        modelOperationMutex.withLock {
            if (sessionSelectionGeneration.get() != closeGeneration || currentSessionId != null) {
                return@withLock
            }
            gemmaInference.cleanupMediaCache()
            if (_modelStatus.value !is com.birkneo.Renai.ai.ModelStatus.Ready) return@withLock
            gemmaInference.loadMutex.withLock {
                engineMutex.withLock {
                    if (sessionSelectionGeneration.get() == closeGeneration && currentSessionId == null) {
                        gemmaInference.resetConversation()
                    }
                }
            }
        }
    }
}
