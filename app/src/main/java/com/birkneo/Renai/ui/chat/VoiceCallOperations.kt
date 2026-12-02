package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ConversationBudgetPolicy
import com.birkneo.Renai.ai.LtmConsolidator
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.WorkspaceContextQueryPolicy
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.util.MediaPersistenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

private const val VOICE_CALL_MODEL_NOT_READY_MESSAGE = "Load a local AI model before starting a voice call turn."

/**
 * State machine for the real-time Voice-to-Voice Conversational Call Mode.
 */
enum class VoiceCallState(val statusTitle: String, val statusSubtitle: String) {
    IDLE("Ready", "Tap to begin voice conversation"),
    LISTENING("Listening...", "Speak naturally — auto-sends on pause"),
    MICROPHONE_ERROR("Microphone unavailable", "Tap the orb to try again"),
    RETRIEVING_MEMORY("Recalling Context...", "Searching LTM & Episodic Memory"),
    THINKING("Synthesizing...", "Generating response with warm KV cache"),
    SPEAKING("Speaking", "Tap orb or speak to interrupt"),
    MUTED("Microphone Muted", "Tap mute button to resume listening")
}

/**
 * Live RAG & Memory telemetry surfaced on the Voice Call Screen so the user can see
 * how LTM & Episodic RAG expand context across long multi-turn calls.
 */
data class VoiceCallMemoryTelemetry(
    val ltmAnchorsCount: Int = 0,
    val episodicRecallsCount: Int = 0,
    val workspaceChunksAttached: Boolean = false,
    val kvCacheWarm: Boolean = false,
    val ragLatencyMs: Long = 0L,
    val turnCountInCall: Int = 0
)

fun ChatViewModel.startVoiceCall(sessionId: String) {
    if (_isVoiceCallActive.value && currentSessionId == sessionId) return

    stopGeneration()
    stopSpeaking()
    _isVoiceCallActive.value = true
    _voiceCallSeconds.value = 0L
    _voiceCallUserSubtitle.value = ""
    _voiceCallAiSubtitle.value = ""
    _isVoiceCallMuted.value = false

    // Ensure session is open
    if (currentSessionId != sessionId) {
        selectSession(sessionId)
    }

    // Start call duration timer
    voiceCallTimerJob?.cancel()
    voiceCallTimerJob = viewModelScope.launch {
        while (_isVoiceCallActive.value) {
            delay(1000L)
            _voiceCallSeconds.value += 1L
        }
    }

    // Arm listening immediately
    com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
        subsystem = "voice",
        name = "call_started",
        message = "Voice call started for session $sessionId",
        attributes = mapOf("sessionId" to sessionId)
    )
    armVoiceCallListening()
}

fun ChatViewModel.endVoiceCall() {
    _isVoiceCallActive.value = false
    _voiceCallState.value = VoiceCallState.IDLE
    voiceCallTimerJob?.cancel()
    voiceCallTimerJob = null
    voiceCallTurnJob?.cancel()
    voiceCallTurnJob = null
    voiceSttEngine.stopListening()
    stopSpeaking()
    stopGeneration()
    ModelPersistenceService.updateStatus(getApplication(), false)
    com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
        subsystem = "voice",
        name = "call_ended",
        message = "Voice call ended",
        attributes = mapOf("durationSec" to _voiceCallSeconds.value.toString())
    )
}

fun ChatViewModel.toggleVoiceCallMute() {
    val newMuted = !_isVoiceCallMuted.value
    _isVoiceCallMuted.value = newMuted
    if (newMuted) {
        voiceSttEngine.stopListening()
        if (_voiceCallState.value == VoiceCallState.LISTENING) {
            _voiceCallState.value = VoiceCallState.MUTED
        }
    } else {
        if (_voiceCallState.value == VoiceCallState.MUTED || _voiceCallState.value == VoiceCallState.IDLE) {
            armVoiceCallListening()
        }
    }
}

/**
 * Instant Barge-In: stops AI speech or generation immediately and re-arms the microphone
 * so the user can interrupt the assistant mid-sentence just like a real phone call.
 */
fun ChatViewModel.bargeInVoiceCall() {
    if (!_isVoiceCallActive.value) return
    voiceCallTurnJob?.cancel()
    voiceCallTurnJob = null
    stopSpeaking()
    stopGeneration()
    _isVoiceCallMuted.value = false
    _voiceCallAiSubtitle.value = ""
    armVoiceCallListening()
}

/**
 * Manually commits the user's current speech immediately if they tap the orb while speaking.
 */
fun ChatViewModel.commitVoiceCallSpeechNow() {
    if (_voiceCallState.value == VoiceCallState.LISTENING) {
        voiceSttEngine.forceCommitCurrentSpeech()
    }
}

internal fun ChatViewModel.armVoiceCallListening() {
    if (!_isVoiceCallActive.value) return
    if (_isVoiceCallMuted.value) {
        _voiceCallState.value = VoiceCallState.MUTED
        return
    }

    stopSpeaking()
    _voiceCallState.value = VoiceCallState.LISTENING

    voiceSttEngine.startListening(
        onCommitted = { recognizedText, fallbackAudioUri ->
            if (_isVoiceCallActive.value) {
                processVoiceCallUserTurn(recognizedText, fallbackAudioUri)
            }
        },
        onSilenceTimeoutRetry = {
            // Re-arm listening seamlessly if nothing was spoken during the window
            if (_isVoiceCallActive.value &&
                !_isVoiceCallMuted.value &&
                _voiceCallState.value == VoiceCallState.LISTENING
            ) {
                viewModelScope.launch {
                    delay(180L)
                    if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                        armVoiceCallListening()
                    }
                }
            }
        },
        onMicrophoneError = { message ->
            if (_isVoiceCallActive.value) {
                _voiceCallState.value = VoiceCallState.MICROPHONE_ERROR
                _voiceCallAiSubtitle.value = message
            }
        }
    )
}

private fun ChatViewModel.processVoiceCallUserTurn(
    recognizedText: String,
    fallbackAudioUri: String?
) {
    val sessionId = currentSessionId ?: return
    val cleanUserText = recognizedText.trim()
    if (cleanUserText.isEmpty() && fallbackAudioUri == null) {
        armVoiceCallListening()
        return
    }

    if (_modelStatus.value !is ModelStatus.Ready) {
        _voiceCallUserSubtitle.value = cleanUserText
        _voiceCallAiSubtitle.value = VOICE_CALL_MODEL_NOT_READY_MESSAGE
        if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
            armVoiceCallListening()
        } else if (_isVoiceCallActive.value) {
            _voiceCallState.value = VoiceCallState.MUTED
        }
        return
    }

    _voiceCallUserSubtitle.value = if (fallbackAudioUri != null && cleanUserText.startsWith("Respond naturally")) {
        "🎤 [Voice Audio Turn]"
    } else {
        cleanUserText
    }
    _voiceCallAiSubtitle.value = ""
    _voiceCallState.value = VoiceCallState.RETRIEVING_MEMORY

    voiceCallTurnJob?.cancel()
    voiceCallTurnJob = viewModelScope.launch {
        val thisTurn = currentCoroutineContext()[Job]
        try {
            withContext(Dispatchers.Default) {
                val userMsgId = UUID.randomUUID().toString()
                val persistedAudioUri = fallbackAudioUri?.let {
                    try {
                        withContext(Dispatchers.IO) {
                            MediaPersistenceManager.persistMedia(getApplication(), it)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (cleanUserText.isBlank() || cleanUserText.startsWith("Respond naturally")) {
                            throw error
                        }
                        android.util.Log.w(
                            "VoiceCallOperations",
                            "Could not persist voice audio; continuing with its recognized transcript",
                            error
                        )
                        null
                    }
                }

                // 1. Persist user message to Room DB & auto-title session if first message
                val currentMessages = repository.getMessagesForSession(sessionId).first()
                if (currentMessages.isEmpty() && cleanUserText.isNotBlank()) {
                    val newTitle = cleanUserText.take(30) + if (cleanUserText.length > 30) "..." else ""
                    repository.updateSessionTitle(sessionId, newTitle)
                }

                repository.insertMessage(
                    sessionId = sessionId,
                    message = ChatMessage(
                        id = userMsgId,
                        role = MessageRole.USER,
                        text = cleanUserText,
                        audioUri = persistedAudioUri
                    )
                )

                // 2. Execute 3-Tier Extended RAG Pre-Pass (Semantic LTM + Episodic Chat Recall + Workspace Context)
                val ragStartMs = System.currentTimeMillis()
                val retrievalBudget = com.birkneo.Renai.ai.ExtendedContextBudget.forTokenCapacity(gemmaInference.currentMaxTokens)
                val session = repository.getSessionById(sessionId)
                val episodicScanLimit = ConversationBudgetPolicy.historyScanLimit(
                    gemmaInference.currentMaxTokens,
                    baselineLimit = 80
                )
                val allRecentChrono = repository.getRecentMessages(sessionId, episodicScanLimit)
                val retrievalQuery = com.birkneo.Renai.ai.ContextualRetrievalQuery.build(
                    currentQuery = cleanUserText,
                    recentMessagesChronological = allRecentChrono,
                    excludeMessageId = userMsgId
                )
                val activeLtmFacts = repository.getActiveLtmFacts(sessionId, embeddingInference::embedDocumentForLtm)
                val fullLtm = session?.longTermMemory ?: ""

                val relevantLtmFragments = if (activeLtmFacts.isNotEmpty() && cleanUserText.isNotBlank()) {
                    val rankedFacts = embeddingInference.rankLtmFacts(
                        retrievalQuery,
                        activeLtmFacts,
                        topK = retrievalBudget.ltmFactTopK
                    )
                    repository.recordLtmFactAccess(sessionId, rankedFacts.map { it.id })
                    rankedFacts.map { it.toTaggedLine() }
                } else if (fullLtm.isNotEmpty() && cleanUserText.isNotBlank()) {
                    val chunks = LtmConsolidator.splitIntoAtomicFragments(fullLtm)
                    if (chunks.isNotEmpty()) {
                        embeddingInference.rankFragments(retrievalQuery, chunks, topK = retrievalBudget.ltmFactTopK)
                    } else emptyList()
                } else emptyList()

                val episodicCandidates = LtmConsolidator.buildEpisodicExchangeChunks(
                    allMessagesChronological = allRecentChrono,
                    seededMessageCount = 10,
                    excludeMsgId = userMsgId,
                    maxSnippetChars = retrievalBudget.episodicMaxSnippetChars
                )
                val relevantEpisodicFragments = if (episodicCandidates.isNotEmpty() && cleanUserText.isNotBlank()) {
                    embeddingInference.rankFragments(retrievalQuery, episodicCandidates, topK = retrievalBudget.episodicTopK)
                } else emptyList()

                val isWorkspaceOn = settingsManager.workspaceEnabled.first()
                val workspaceFiles = _activeProjectFiles.value
                val shouldAttachWorkspaceContext = isWorkspaceOn && workspaceFiles.isNotEmpty() &&
                    WorkspaceContextQueryPolicy.shouldRetrieveForTurn(
                        currentQuery = cleanUserText,
                        contextualRetrievalQuery = retrievalQuery,
                        filePaths = workspaceFiles.map { it.path }
                    )
                var matchedWorkspaceChunks: List<com.birkneo.Renai.data.workspace.CodeChunk> = emptyList()
                val extendedWorkspaceContext = if (shouldAttachWorkspaceContext) {
                    val ragPipeline = GemmaContainer.getWorkspaceRagPipeline(getApplication())
                    matchedWorkspaceChunks = ragPipeline.retrieveExtendedContext(
                        query = retrievalQuery,
                        files = workspaceFiles,
                        topK = retrievalBudget.workspaceTopK,
                        enableParentExpansion = true,
                        maxParentSpanLines = retrievalBudget.workspaceParentSpanLines
                    )
                    ragPipeline.formatExtendedContext(
                        matchedWorkspaceChunks,
                        maxChars = retrievalBudget.voiceWorkspaceMaxChars
                    )
                } else ""

                val ragElapsedMs = System.currentTimeMillis() - ragStartMs
                val wasKvWarmBeforeTurn = inferenceSessionId == sessionId && gemmaInference.isConversationActive()

                _voiceCallMemoryTelemetry.update { prev ->
                    VoiceCallMemoryTelemetry(
                        ltmAnchorsCount = relevantLtmFragments.size,
                        episodicRecallsCount = relevantEpisodicFragments.size,
                        workspaceChunksAttached = extendedWorkspaceContext.isNotBlank(),
                        kvCacheWarm = wasKvWarmBeforeTurn,
                        ragLatencyMs = ragElapsedMs,
                        turnCountInCall = prev.turnCountInCall + 1
                    )
                }

                // Serialize against model changes and Image Studio, then acquire the engine locks.
                _voiceCallState.value = VoiceCallState.THINKING
                _isGenerating.value = true

                modelOperationMutex.withLock {
                gemmaInference.loadMutex.withLock {
                    engineMutex.withLock {
                        val assistantMessageId = UUID.randomUUID().toString()
                        try {
                            ModelPersistenceService.updateStatus(getApplication(), true)

                            if (modelStatus.value !is ModelStatus.Ready) {
                                _voiceCallAiSubtitle.value = VOICE_CALL_MODEL_NOT_READY_MESSAGE
                                repository.insertMessage(
                                    sessionId = sessionId,
                                    message = ChatMessage(
                                        id = assistantMessageId,
                                        role = MessageRole.ASSISTANT,
                                        text = "This voice turn was not answered because the local model became unavailable. $VOICE_CALL_MODEL_NOT_READY_MESSAGE"
                                    )
                                )
                                if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                                    armVoiceCallListening()
                                } else if (_isVoiceCallActive.value) {
                                    _voiceCallState.value = VoiceCallState.MUTED
                                }
                                return@withLock
                            }

                            val turnPrompt = prepareInferenceForSession(
                                sessionId = sessionId,
                                userInput = cleanUserText,
                                excludeMsgId = userMsgId,
                                precalculatedRagFragments = relevantLtmFragments,
                                precalculatedEpisodicFragments = relevantEpisodicFragments,
                                precalculatedWorkspaceContext = extendedWorkspaceContext,
                                precalculatedWorkspaceChunks = matchedWorkspaceChunks,
                                voiceCallMode = true
                            )

                            // Start the incremental clause-streaming TTS turn
                            ttsManager.startStreamingTurn(
                                onComplete = {
                                    // As soon as the AI finishes speaking all clauses, automatically re-arm listening!
                                    if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                                        armVoiceCallListening()
                                    } else if (_isVoiceCallActive.value && _isVoiceCallMuted.value) {
                                        _voiceCallState.value = VoiceCallState.MUTED
                                    }
                                },
                                onError = {
                                    if (voiceCallTurnJob === thisTurn) {
                                        _voiceCallAiSubtitle.value = "Voice playback failed. The response is still being saved."
                                    }
                                }
                            )

                            val fullResponseAccumulator = StringBuilder()
                            val pendingClauseBuffer = StringBuilder()
                            var inThoughtBlock = false
                            var firstClauseDispatched = false
                            val startTime = System.currentTimeMillis()
                            var firstTokenTime = 0L
                            var tokenCount = 0

                            _streamingMessage.value = ChatMessage(
                                id = assistantMessageId,
                                role = MessageRole.ASSISTANT,
                                text = "",
                                isStreaming = true,
                                isThinking = false
                            )

                            gemmaInference.sendMessage(
                                text = turnPrompt,
                                imageUri = null,
                                audioUri = persistedAudioUri
                            )?.collect { token ->
                                if (firstTokenTime == 0L) firstTokenTime = System.currentTimeMillis()
                                tokenCount++
                                fullResponseAccumulator.append(token)

                                val rawSoFar = fullResponseAccumulator.toString()
                                val THOUGHT_START = Regex("(?i)<think>|<thought>|<\\|channel>thought")
                                val THOUGHT_END = Regex("(?i)</think>|</thought>|<channel\\|>")

                                val hasThoughtStart = rawSoFar.contains(THOUGHT_START)
                                val hasThoughtEnd = rawSoFar.contains(THOUGHT_END)
                                inThoughtBlock = hasThoughtStart && !hasThoughtEnd

                                if (!inThoughtBlock) {
                                    val visibleText = if (hasThoughtEnd) {
                                        rawSoFar.split(THOUGHT_END, limit = 2).lastOrNull()?.trimStart() ?: ""
                                    } else {
                                        rawSoFar.trimStart()
                                    }

                                    _voiceCallAiSubtitle.value = visibleText
                                    _streamingMessage.update { it?.copy(text = visibleText, isThinking = false) }

                                    // Append token to clause buffer and flush completed clauses to TTS immediately
                                    pendingClauseBuffer.append(token)
                                    val bufferStr = pendingClauseBuffer.toString()

                                    // Flush first clause aggressively (at comma or sentence end >= 24 chars) for sub-1s TTFA
                                    val flushBoundaryIdx = findStreamingClauseBoundary(
                                        buffer = bufferStr,
                                        isFirstClause = !firstClauseDispatched
                                    )
                                    if (flushBoundaryIdx > 0) {
                                        val readyClause = bufferStr.substring(0, flushBoundaryIdx)
                                            .replace(Regex("(?i)</think>|</thought>|<channel\\|>"), "")
                                            .trim()
                                        pendingClauseBuffer.delete(0, flushBoundaryIdx)
                                        if (readyClause.isNotBlank()) {
                                            firstClauseDispatched = true
                                            _voiceCallState.value = VoiceCallState.SPEAKING
                                            ttsManager.enqueueStreamingClause(readyClause)
                                        }
                                    }
                                }
                            }

                            // Flush any remaining trailing text in pendingClauseBuffer
                            val remainder = pendingClauseBuffer.toString()
                                .replace(Regex("(?i)<think>[\\s\\S]*?</think>|<thought>[\\s\\S]*?</thought>|<\\|channel>thought[\\s\\S]*?<channel\\|>"), "")
                                .replace(Regex("(?i)</think>|</thought>|<channel\\|>"), "")
                                .trim()
                            if (remainder.isNotBlank()) {
                                _voiceCallState.value = VoiceCallState.SPEAKING
                                ttsManager.enqueueStreamingClause(remainder)
                            }
                            ttsManager.finishStreamingTurn()

                            // Save final clean assistant message to Room DB & trigger background LTM consolidation every 4 turns
                            val finalCleanText = fullResponseAccumulator.toString()
                                .replace(Regex("<thought>[\\s\\S]*?</thought>"), "")
                                .trim()

                            if (finalCleanText.isNotBlank()) {
                                val endTime = System.currentTimeMillis()
                                val totalDuration = (endTime - firstTokenTime) / 1000f
                                if (totalDuration > 0 && firstTokenTime > 0L) {
                                    updateVitals(firstTokenTime - startTime, tokenCount / totalDuration)
                                }

                                repository.insertMessage(
                                    sessionId = sessionId,
                                    message = ChatMessage(
                                        id = assistantMessageId,
                                        role = MessageRole.ASSISTANT,
                                        text = finalCleanText
                                    )
                                )

                                val count = (sessionMessageCounters[sessionId] ?: 0) + 1
                                sessionMessageCounters[sessionId] = count
                                if (count >= 4) {
                                    sessionMessageCounters[sessionId] = 0
                                    generateLongTermMemory(sessionId, allowAfterTurn = true)
                                }
                            } else if (_isVoiceCallActive.value) {
                                armVoiceCallListening()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            if (voiceCallTurnJob === thisTurn) {
                                _voiceCallAiSubtitle.value = "Connection interrupted: ${e.message ?: e.javaClass.simpleName}"
                                ttsManager.finishStreamingTurn()
                                if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                                    delay(1200L)
                                    if (voiceCallTurnJob === thisTurn && _isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                                        armVoiceCallListening()
                                    }
                                }
                            }
                        } finally {
                            if (voiceCallTurnJob === thisTurn || !_isVoiceCallActive.value) {
                                _streamingMessage.value = null
                                _isGenerating.value = false
                                ModelPersistenceService.updateStatus(getApplication(), false)
                            }
                        }
                    }
                }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (voiceCallTurnJob !== thisTurn) return@launch

            android.util.Log.e("VoiceCallOperations", "Voice turn failed before inference recovery", error)
            _streamingMessage.value = null
            _isGenerating.value = false
            ModelPersistenceService.updateStatus(getApplication(), false)
            _voiceCallAiSubtitle.value = "Connection interrupted: ${error.message ?: error.javaClass.simpleName}"

            if (_isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                delay(1200L)
                if (voiceCallTurnJob === thisTurn && _isVoiceCallActive.value && !_isVoiceCallMuted.value) {
                    armVoiceCallListening()
                }
            }
        } finally {
            if (voiceCallTurnJob === thisTurn) {
                voiceCallTurnJob = null
            }
        }
    }
}

/**
 * Finds the earliest natural clause or sentence boundary in [buffer] so `KokoroOnnxEngine` can
 * start synthesizing audio while `GemmaInference` is still streaming subsequent tokens.
 */
internal fun findStreamingClauseBoundary(buffer: String, isFirstClause: Boolean): Int {
    val minLen = if (isFirstClause) 16 else 40
    if (buffer.length < minLen) return -1

    // Look for sentence terminators (. ! ? \n)
    for (i in minLen until buffer.length) {
        val c = buffer[i - 1]
        val next = buffer[i]
        if ((c == '.' || c == '!' || c == '?' || c == ';') && (next == ' ' || next == '\n')) {
            // Avoid splitting on decimal points like "3.14"
            if (c == '.' && i >= 2 && buffer[i - 2].isDigit()) continue
            return i
        }
        if (c == '\n') {
            return i
        }
    }

    // For the very first clause (or long clauses > 85 chars), split at a comma/colon/dash for ultra-low TTFA
    val commaThreshold = if (isFirstClause) 16 else 85
    if (buffer.length >= commaThreshold) {
        for (i in commaThreshold until buffer.length) {
            val c = buffer[i - 1]
            val next = buffer[i]
            if ((c == ',' || c == ':' || c == '—') && next == ' ') {
                return i
            }
        }
    }

    return -1
}
