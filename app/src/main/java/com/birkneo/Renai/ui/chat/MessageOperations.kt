package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ExtendedContextBudget
import com.birkneo.Renai.ai.LtmConsolidator
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.debug.withDebugLock
import com.birkneo.Renai.util.MediaPersistenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

fun ChatViewModel.sendMessage(text: String, onSent: () -> Unit = {}): Boolean {
    val sessionId = currentSessionId ?: return false
    if (text.isBlank() && pendingImageUri.value == null && pendingAudioUri.value == null && pendingTextDocument.value == null) return false
    if (isGenerating.value || _isSendingMessage.value) return false

    _isSendingMessage.value = true
    _messageSendError.value = null

    val imageUri = pendingImageUri.value
    val audioUri = pendingAudioUri.value
    val document = pendingTextDocument.value
    
    _pendingImageUri.value = null
    _pendingAudioUri.value = null
    _pendingTextDocument.value = null
    _textDocumentError.value = null

    viewModelScope.launch {
        val msgId = UUID.randomUUID().toString()
        var persistedImage: String? = null
        var persistedAudio: String? = null
        var messageCommitted = false
        try {
            val session = repository.getSessionById(sessionId)

            // PERSIST MEDIA: Move files from temporary URIs to permanent storage off the UI thread.
            persistedImage = withContext(Dispatchers.IO) {
                MediaPersistenceManager.persistMedia(getApplication(), imageUri)
            }
            persistedAudio = withContext(Dispatchers.IO) {
                MediaPersistenceManager.persistMedia(getApplication(), audioUri)
            }

            repository.insertMessage(
                sessionId,
                ChatMessage(
                    id = msgId,
                    role = MessageRole.USER,
                    text = text,
                    imageUri = persistedImage,
                    audioUri = persistedAudio,
                    documentName = document?.name,
                    documentText = document?.text
                )
            )
            messageCommitted = true

            if (currentSessionId == sessionId) {
                // Keep a committed user turn from being resubmitted if later setup fails.
                clearPendingAttachments()
                onSent()
            }

            if (session?.title == "New Chat") {
                val newTitle = if (text.length > 20) text.take(17) + "..."
                    else if (text.isBlank()) document?.name ?: "Media Message"
                    else text
                try {
                    repository.updateSessionTitle(sessionId, newTitle)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("MessageOperations", "Unable to update the session title", error)
                }
            }

            if (currentSessionId == sessionId) {
                // The message is durable before clearing draft attachments or starting inference.
                clearPendingAttachments()
                retriggerInference(
                    text,
                    persistedImage,
                    persistedAudio,
                    msgId,
                    document?.name,
                    document?.text
                )
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (currentSessionId == sessionId && !messageCommitted) restorePendingSend(imageUri, audioUri, document)
            throw cancelled
        } catch (error: Exception) {
            if (!messageCommitted) {
                try {
                    deleteUnreferencedMediaForMessages(
                        listOf(
                            ChatMessage(
                                id = msgId,
                                role = MessageRole.USER,
                                text = text,
                                imageUri = persistedImage,
                                audioUri = persistedAudio
                            )
                        )
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (cleanupError: Exception) {
                    android.util.Log.w("MessageOperations", "Unable to clean up an unsent attachment", cleanupError)
                }
                if (currentSessionId == sessionId) restorePendingSend(imageUri, audioUri, document)
            }
            if (currentSessionId == sessionId) {
                _messageSendError.value = if (messageCommitted) {
                    "Message saved, but its response could not be started."
                } else {
                    error.message ?: "Could not send this message. Your draft is still available."
                }
            }
            android.util.Log.e("MessageOperations", "Unable to send chat message $msgId", error)
        } finally {
            _isSendingMessage.value = false
        }
    }
    return true
}

private fun ChatViewModel.restorePendingSend(
    imageUri: String?,
    audioUri: String?,
    document: com.birkneo.Renai.data.TextDocumentAttachment?
) {
    if (_pendingImageUri.value == null) _pendingImageUri.value = imageUri
    if (_pendingAudioUri.value == null) _pendingAudioUri.value = audioUri
    if (_pendingTextDocument.value == null) _pendingTextDocument.value = document
}

fun ChatViewModel.clearMessageSendError() {
    _messageSendError.value = null
}

fun ChatViewModel.deleteMessageById(messageId: String) {
    val sessionId = currentSessionId ?: return
    viewModelScope.launch {
        val target = repository.getMessageById(sessionId, messageId)
        repository.deleteMessageById(sessionId, messageId)
        if (target != null) deleteUnreferencedMediaForMessages(listOf(target))
        inferenceSessionId = null
    }
}

internal suspend fun ChatViewModel.deleteUnreferencedMediaForMessages(messages: List<ChatMessage>) {
    deleteUnreferencedMediaPaths(messages.flatMap { listOf(it.imageUri, it.audioUri) })
}

internal suspend fun ChatViewModel.deleteUnreferencedMediaPaths(paths: Iterable<String?>) {
    val referencedPaths = try {
        repository.getReferencedMediaPaths()
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        android.util.Log.w("MessageOperations", "Unable to verify media references before cleanup", error)
        return
    }
    paths.asSequence()
        .filterNotNull()
        .distinct()
        .filterNot(referencedPaths::contains)
        .forEach { MediaPersistenceManager.deleteMedia(getApplication(), it) }
}

internal suspend fun ChatViewModel.clearMessagesAndMediaForSession(sessionId: String) {
    val messages = repository.getRecentMessages(sessionId, Int.MAX_VALUE)
    repository.clearMessagesForSession(sessionId)
    deleteUnreferencedMediaForMessages(messages)
}

fun ChatViewModel.editMessage(messageId: String, newText: String) {
    if (isGenerating.value) return
    val sessionId = currentSessionId ?: return
    viewModelScope.launch {
        try {
            repository.updateMessageText(sessionId, messageId, newText)
            inferenceSessionId = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("MessageOperations", "Unable to edit message $messageId", e)
        }
    }
}

fun ChatViewModel.undoLastExchange() {
    val sessionId = currentSessionId ?: return
    if (isGenerating.value) return
    
    viewModelScope.launch {
        stopGeneration()
        val lastMsg = repository.getLastMessage(sessionId)
        if (lastMsg != null) {
            repository.deleteMessageById(sessionId, lastMsg.id)
            deleteUnreferencedMediaForMessages(listOf(lastMsg))
            val precedingMsg = repository.getLastMessage(sessionId)
            if (precedingMsg?.role == MessageRole.USER) {
                repository.deleteMessageById(sessionId, precedingMsg.id)
                deleteUnreferencedMediaForMessages(listOf(precedingMsg))
            }
        }
        inferenceSessionId = null
    }
}

fun ChatViewModel.regenerateResponse() {
    val sessionId = currentSessionId ?: return
    stopGeneration()
    
    viewModelScope.launch {
        try {
            val lastMsg = repository.getLastMessage(sessionId)
            if (lastMsg?.role == MessageRole.ASSISTANT) {
                repository.deleteMessageById(sessionId, lastMsg.id)
                deleteUnreferencedMediaForMessages(listOf(lastMsg))
                inferenceSessionId = null
                val userMsg = repository.getLastMessage(sessionId)
                if (userMsg?.role == MessageRole.USER) {
                    retriggerInference(
                        userMsg.text,
                        userMsg.imageUri,
                        userMsg.audioUri,
                        userMsg.id,
                        userMsg.documentName,
                        userMsg.documentText
                    )
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _isGenerating.value = false
            ModelPersistenceService.updateStatus(getApplication(), false)
            android.util.Log.e("MessageOperations", "Unable to regenerate the last response", e)
        }
    }
}

fun ChatViewModel.clearChat() {
    val sessionId = currentSessionId ?: return
    viewModelScope.launch {
        stopGeneration()
        clearMessagesAndMediaForSession(sessionId)
        repository.updateSessionMemory(sessionId, null)
        inferenceSessionId = null
    }
}

fun ChatViewModel.clearChatMemory(sessionId: String) {
    viewModelScope.launch {
        repository.updateSessionMemory(sessionId, null)
        repository.clearConversationDigest(sessionId)
    }
}

fun ChatViewModel.generateLongTermMemory(sessionId: String, allowAfterTurn: Boolean = false) {
    // PROACTIVE: Avoid starting summarization if the user is actively recording or already compressing
    if (isRecording.value || isCompressingContext.value || (!allowAfterTurn && isGenerating.value)) {
        android.util.Log.d("ChatViewModel", "Deferring LTM generation: User is active.")
        return
    }

    viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        // Wait briefly if called right at the end of a turn so _isGenerating settles to false
        if (allowAfterTurn && isGenerating.value) {
            kotlinx.coroutines.delay(120)
        }
        if (isGenerating.value || isRecording.value || isCompressingContext.value) return@launch

        // Serialize with model replacement / Image Studio before acquiring engine locks.
        modelOperationMutex.withDebugLock("modelOperationMutex", "generateLongTermMemory") {
        gemmaInference.loadMutex.withDebugLock("loadMutex", "generateLongTermMemory") {
            engineMutex.withDebugLock("engineMutex", "generateLongTermMemory") {
                if (isGenerating.value || isRecording.value) return@withDebugLock
                val session = repository.getSessionById(sessionId)
                val msgList = repository.getRecentMessages(sessionId, 12)
                
                if (msgList.size < 2) return@withDebugLock
                
                _isCompressingContext.value = true
                try {
                    val textToSummarize = msgList.filter { it.text.isNotBlank() }
                        .joinToString("\n") { "${it.role}: ${it.text.take(400)}" }

                    if (textToSummarize.isBlank()) return@withDebugLock

                    val existingFacts = repository.getActiveLtmFacts(sessionId, embeddingInference::embedDocumentForLtm)
                    val factCandidateLimit = (ExtendedContextBudget.forTokenCapacity(gemmaInference.currentMaxTokens)
                        .ltmFactTopK * 2).coerceAtMost(LtmConsolidator.MAX_ATOMIC_MEMORIES)
                    val relevantMemoryLines = if (existingFacts.isNotEmpty()) {
                        embeddingInference.rankLtmFacts(
                            query = textToSummarize,
                            facts = existingFacts,
                            topK = factCandidateLimit
                        ).map { it.toTaggedLine() }
                    } else {
                        val legacyLines = session?.longTermMemory.orEmpty()
                            .lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                        embeddingInference.rankFragments(
                            query = textToSummarize,
                            fragments = legacyLines,
                            topK = factCandidateLimit
                        )
                    }
                    
                    android.util.Log.d("ChatViewModel", "Starting structured LTM reconciliation (ADD/UPDATE/DELETE)...")
                    val rawModelOps = kotlinx.coroutines.withContext(gemmaInference.backgroundTaskDispatcher) {
                        gemmaInference.generateRawLtmOperationsInternal(
                            currentLtm = relevantMemoryLines.joinToString("\n"),
                            newSegment = textToSummarize
                        )
                    }
                    
                    if (!rawModelOps.isNullOrBlank()) {
                        embeddingInference.ensureLoaded()
                        val reconciled = repository.reconcileAndSaveSessionLtm(
                            sessionId = sessionId,
                            rawModelOutput = rawModelOps,
                            embedder = embeddingInference::embedDocumentForLtm
                        )
                        android.util.Log.d(
                            "ChatViewModel",
                            "LTM reconciled: ${reconciled.activeFacts.size} active, ${reconciled.invalidatedFacts.size} invalidated (KV cache preserved)."
                        )
                        com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                            subsystem = "ltm",
                            name = "reconciled",
                            message = "LTM reconciled for $sessionId: ${reconciled.activeFacts.size} active, ${reconciled.invalidatedFacts.size} invalidated, ${reconciled.operations.size} ops",
                            attributes = mapOf(
                                "sessionId" to sessionId,
                                "active" to reconciled.activeFacts.size.toString(),
                                "invalidated" to reconciled.invalidatedFacts.size.toString()
                            )
                        )
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    android.util.Log.e("ChatViewModel", "LTM generation failed", e)
                } finally {
                    _isCompressingContext.value = false
                }
            }
        }
        }
    }
}
