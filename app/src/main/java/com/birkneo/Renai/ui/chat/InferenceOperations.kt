package com.birkneo.Renai.ui.chat

import android.util.Log
import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.PromptArchitect
import com.birkneo.Renai.ai.ExtendedContextBudget
import com.birkneo.Renai.ai.ConversationBudgetPolicy
import com.birkneo.Renai.ai.WorkspaceContextQueryPolicy
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.debug.withDebugLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.update
import java.util.UUID

internal fun splitLtmIntoFragments(fullLtm: String): List<String> {
    return com.birkneo.Renai.ai.LtmConsolidator.splitIntoAtomicFragments(fullLtm)
}

internal suspend fun ChatViewModel.prepareInferenceForSession(
    sessionId: String,
    userInput: String = "",
    excludeMsgId: String? = null,
    precalculatedRagFragments: List<String>? = null,
    precalculatedEpisodicFragments: List<String>? = null,
    precalculatedWorkspaceContext: String = "",
    precalculatedWorkspaceChunks: List<com.birkneo.Renai.data.workspace.CodeChunk>? = null,
    voiceCallMode: Boolean = false,
    attachedDocumentName: String? = null,
    attachedDocumentText: String? = null
): String {
    val temp = settingsManager.temperature.first()
    val topK = settingsManager.topK.first()
    val topP = settingsManager.topP.first()
    val minP = settingsManager.minP.first()
    val repeatPenalty = settingsManager.repeatPenalty.first()
    val maxTokensTotal = gemmaInference.currentMaxTokens
    val retrievalBudget = ExtendedContextBudget.forTokenCapacity(maxTokensTotal)
    val runtimeBridgeDesc = gemmaInference.getRuntimeBridgeSummary()
    val transpilerReport = gemmaInference.lastTranspilationResult

    val session = repository.getSessionById(sessionId)
    val conversationDigest = repository.getConversationDigest(sessionId)
    val activeLtmFacts = repository.getActiveLtmFacts(sessionId, embeddingInference::embedDocumentForLtm)
    val fullLtm = if (activeLtmFacts.isNotEmpty()) {
        activeLtmFacts.joinToString("\n") { it.toTaggedLine() }
    } else {
        session?.longTermMemory ?: ""
    }
    val persona = session?.persona ?: ""

    // 1. Semantic + Lexical Hybrid RAG Retrieval over discrete LtmFactEntity rows (injected dynamically into the active user turn)
    val ragStartTime = System.currentTimeMillis()
    val relevantLtmFragments = precalculatedRagFragments ?: if (activeLtmFacts.isNotEmpty() && userInput.isNotBlank()) {
        val rankedFacts = embeddingInference.rankLtmFacts(userInput, activeLtmFacts, topK = retrievalBudget.ltmFactTopK)
        repository.recordLtmFactAccess(sessionId, rankedFacts.map { it.id })
        rankedFacts.map { it.toTaggedLine() }
    } else if (fullLtm.isNotEmpty() && userInput.isNotBlank()) {
        val chunks = splitLtmIntoFragments(fullLtm)
        if (chunks.isNotEmpty()) {
            embeddingInference.rankFragments(userInput, chunks, topK = retrievalBudget.ltmFactTopK)
        } else emptyList()
    } else emptyList()
    val episodicFragments = precalculatedEpisodicFragments ?: emptyList()
    val ragDuration = System.currentTimeMillis() - ragStartTime

    val isWebEnabled = settingsManager.webBrowsingEnabled.first()

    // 2. Static System Prompt Baseline (invariant across turns to preserve LiteRT KV cache)
    val staticSystemPrompt = PromptArchitect.constructStaticSystemPrompt(
        session = session,
        persona = persona,
        conversationDigest = conversationDigest.text,
        webBrowsingEnabled = isWebEnabled
    )
    val activeTurnReasoningMode = if (voiceCallMode) false else session?.isReasoningMode
    val maxGenTokens = ConversationBudgetPolicy.generationReserve(
        contextLimit = maxTokensTotal,
        configuredGenerationTokens = maxTokensTotal,
        isGguf = gemmaInference.getActiveEngineType() == com.birkneo.Renai.ai.engine.EngineType.GGUF
    )
    val inputContextLimit = ConversationBudgetPolicy.inputTokenLimit(maxTokensTotal, maxGenTokens)
    val historySectionPrefix = "\n\nRECENT CONVERSATION HISTORY:\n"
    // Reserve space for the typed request first; attached documents are excerpted into the remaining turn budget.
    val minimumTurnTokens = gemmaInference.estimateTokens(
        PromptArchitect.constructUserTurnPrompt(
            userInput = userInput,
            voiceCallMode = voiceCallMode,
            isReasoningMode = activeTurnReasoningMode
        )
    )
    val coldTurnBudget = ConversationBudgetPolicy.coldTurnTokenBudget(
        inputLimit = inputContextLimit,
        staticPromptTokens = gemmaInference.estimateTokens(staticSystemPrompt),
        historySectionTokens = gemmaInference.estimateTokens(historySectionPrefix),
        minimumTurnTokens = minimumTurnTokens
    )
    val currentWarmTokens = ConversationBudgetPolicy.warmTokenCount(
        runtimeTokenCount = gemmaInference.currentConversationTokenCount(),
        estimatedTokenCount = sessionWarmTokens[sessionId] ?: 0
    )
    val warmCandidate = !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceColdKvReset() &&
        inferenceSessionId == sessionId &&
        cachedSystemPrompt == staticSystemPrompt &&
        cachedTemperature == temp &&
        cachedTopK == topK &&
        cachedTopP == topP &&
        cachedMaxTokens == maxTokensTotal &&
        gemmaInference.isConversationActive()

    fun buildActiveTurn(maxTokens: Int) = PromptArchitect.constructUserTurnPrompt(
        userInput = userInput,
        relevantLtmFragments = relevantLtmFragments,
        episodicRecallFragments = episodicFragments,
        extendedWorkspaceContext = precalculatedWorkspaceContext,
        extendedWorkspaceChunks = precalculatedWorkspaceChunks,
        voiceCallMode = voiceCallMode,
        isReasoningMode = activeTurnReasoningMode,
        maxTokens = maxTokens,
        estimateTokens = gemmaInference::estimateTokens,
        attachedDocumentName = attachedDocumentName,
        attachedDocumentText = attachedDocumentText
    )

    var activeTurnPreview = buildActiveTurn(
        if (warmCandidate) ConversationBudgetPolicy.remainingTurnTokenBudget(inputContextLimit, currentWarmTokens)
        else coldTurnBudget
    )
    var turnOverheadTokens = gemmaInference.estimateTokens(activeTurnPreview)
    var hasSufficientKvHeadroom = ConversationBudgetPolicy.hasHeadroom(
        currentTokens = currentWarmTokens,
        nextTurnTokens = turnOverheadTokens,
        generationReserve = maxGenTokens,
        contextLimit = maxTokensTotal
    )
    if (warmCandidate && !hasSufficientKvHeadroom) {
        activeTurnPreview = buildActiveTurn(coldTurnBudget)
        turnOverheadTokens = gemmaInference.estimateTokens(activeTurnPreview)
        hasSufficientKvHeadroom = ConversationBudgetPolicy.hasHeadroom(
            currentTokens = currentWarmTokens,
            nextTurnTokens = turnOverheadTokens,
            generationReserve = maxGenTokens,
            contextLimit = maxTokensTotal
        )
    }
    val isKvCacheWarm = warmCandidate && hasSufficientKvHeadroom

    if (isKvCacheWarm) {
        val turnTokens = gemmaInference.estimateTokens(activeTurnPreview)
        val baseTokens = gemmaInference.estimateTokens(staticSystemPrompt)
        com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.recordPromptWaterfall(
            com.birkneo.Renai.debug.DebugPromptWaterfall(
                sessionId = sessionId,
                timestampMs = System.currentTimeMillis(),
                engineType = gemmaInference.getActiveEngineType().name,
                accelerator = runtimeBridgeDesc,
                kvWarm = true,
                kvResetReason = "Warm KV reused",
                maxTokens = maxTokensTotal,
                generationReserveTokens = maxGenTokens,
                inputContextLimitTokens = inputContextLimit,
                staticSystemTokens = baseTokens,
                digestTokens = gemmaInference.estimateTokens(conversationDigest.text),
                seededHistoryTokens = 0,
                seededHistoryCount = 0,
                ltmTokens = gemmaInference.estimateTokens(relevantLtmFragments.joinToString("\n")),
                ltmCount = relevantLtmFragments.size,
                episodicTokens = gemmaInference.estimateTokens(episodicFragments.joinToString("\n")),
                episodicCount = episodicFragments.size,
                workspaceTokens = gemmaInference.estimateTokens(precalculatedWorkspaceContext),
                workspaceChunkCount = precalculatedWorkspaceChunks?.size ?: 0,
                attachedDocTokens = gemmaInference.estimateTokens(attachedDocumentText.orEmpty()),
                userTurnTokens = turnTokens,
                totalEstimatedInputTokens = baseTokens + turnTokens,
                warmOccupancyTokens = currentWarmTokens,
                ragDurationMs = ragDuration,
                rawPromptPreview = activeTurnPreview.take(4000)
            )
        )
        updateInspectionData(
            prompt = "$staticSystemPrompt\n\n--- ACTIVE USER TURN (KV Cache Warm) ---\n$activeTurnPreview",
            summary = """
                KV Cache Status: Warm (Reused — Zero Re-prefill)
                Runtime Engine: $runtimeBridgeDesc
                gguf2litertlm Status: ${transpilerReport?.diagnostics ?: "N/A (Native .litertlm)"}
                Retrieval Mode: ${embeddingInference.getRetrievalModeDescription()}
                RAG Pre-pass: ${ragDuration}ms
                Relevant LTM Fragments: ${relevantLtmFragments.size}
                Episodic Recall Turns: ${episodicFragments.size}
                Workspace RAG Attached: ${precalculatedWorkspaceContext.isNotBlank()}
                Static Base + Turn Tokens: ${baseTokens + turnTokens} / $maxTokensTotal
                Memory Anchor Size: ${fullLtm.length} chars (${activeLtmFacts.size} discrete facts)
                Conversation Continuity Note: ${conversationDigest.text.length} chars
            """.trimIndent()
        )
        return activeTurnPreview
    }

    // 3. Cold Start / Session Switch / Config Change: reserve KV space for generation,
    // then use the engine's token estimate to fit the newest contiguous transcript suffix.
    val baseTokens = gemmaInference.estimateTokens(staticSystemPrompt + historySectionPrefix) + turnOverheadTokens
    val remainingBudgetForWindow = (inputContextLimit - baseTokens).coerceAtLeast(0)
    val historyScanLimit = ConversationBudgetPolicy.historyScanLimit(maxTokensTotal, baselineLimit = 60)
    val chronologicalMessages = repository.getRecentMessages(sessionId, historyScanLimit)
        .filterNot { it.id == excludeMsgId }
    val historyToInclude = com.birkneo.Renai.ai.ConversationHistoryWindow.selectMostRecent(
        chronologicalMessages = chronologicalMessages,
        tokenBudget = remainingBudgetForWindow,
        estimateTokens = gemmaInference::estimateTokens
    )
    val recentHistoryText = historyToInclude.joinToString("\n")

    val seededSystemPrompt = PromptArchitect.constructStaticSystemPrompt(
        session = session,
        persona = persona,
            conversationDigest = conversationDigest.text,
        seedHistoryText = recentHistoryText,
        webBrowsingEnabled = isWebEnabled
    )

    val totalEstimatedTokens = gemmaInference.estimateTokens(seededSystemPrompt) + turnOverheadTokens
    val kvResetReason = when {
        com.birkneo.Renai.debug.DebugFaultHooks.shouldForceColdKvReset() -> "DebugFaultHooks.forceColdKvReset"
        inferenceSessionId != sessionId -> "Session switch/cold start"
        cachedSystemPrompt != staticSystemPrompt -> "Static system prompt or digest changed"
        cachedTemperature != temp || cachedTopK != topK || cachedTopP != topP || cachedMaxTokens != maxTokensTotal -> "Sampler or context config changed"
        !gemmaInference.isConversationActive() -> "Engine conversation inactive"
        else -> "Insufficient KV headroom ($currentWarmTokens + $turnOverheadTokens)"
    }
    com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.recordPromptWaterfall(
        com.birkneo.Renai.debug.DebugPromptWaterfall(
            sessionId = sessionId,
            timestampMs = System.currentTimeMillis(),
            engineType = gemmaInference.getActiveEngineType().name,
            accelerator = runtimeBridgeDesc,
            kvWarm = false,
            kvResetReason = kvResetReason,
            maxTokens = maxTokensTotal,
            generationReserveTokens = maxGenTokens,
            inputContextLimitTokens = inputContextLimit,
            staticSystemTokens = gemmaInference.estimateTokens(staticSystemPrompt),
            digestTokens = gemmaInference.estimateTokens(conversationDigest.text),
            seededHistoryTokens = gemmaInference.estimateTokens(recentHistoryText),
            seededHistoryCount = historyToInclude.size,
            ltmTokens = gemmaInference.estimateTokens(relevantLtmFragments.joinToString("\n")),
            ltmCount = relevantLtmFragments.size,
            episodicTokens = gemmaInference.estimateTokens(episodicFragments.joinToString("\n")),
            episodicCount = episodicFragments.size,
            workspaceTokens = gemmaInference.estimateTokens(precalculatedWorkspaceContext),
            workspaceChunkCount = precalculatedWorkspaceChunks?.size ?: 0,
            attachedDocTokens = gemmaInference.estimateTokens(attachedDocumentText.orEmpty()),
            userTurnTokens = turnOverheadTokens,
            totalEstimatedInputTokens = totalEstimatedTokens,
            warmOccupancyTokens = currentWarmTokens,
            ragDurationMs = ragDuration,
            rawPromptPreview = "$seededSystemPrompt\n\n--- ACTIVE USER TURN ---\n$activeTurnPreview".take(4000)
        )
    )

    // Capture inspection data for the Developer Screen
    updateInspectionData(
        prompt = "$seededSystemPrompt\n\n--- ACTIVE USER TURN ---\n$activeTurnPreview",
        summary = """
            KV Cache Status: Cold Seeded (Initialized)
            Runtime Engine: $runtimeBridgeDesc
            gguf2litertlm Status: ${transpilerReport?.diagnostics ?: "N/A (Native .litertlm)"}
            Retrieval Mode: ${embeddingInference.getRetrievalModeDescription()}
            RAG Pre-pass: ${ragDuration}ms
            Relevant LTM Fragments: ${relevantLtmFragments.size}
            Episodic Recall Turns: ${episodicFragments.size}
            Workspace RAG Attached: ${precalculatedWorkspaceContext.isNotBlank()}
            Total Estimated Tokens: $totalEstimatedTokens / $maxTokensTotal
            Seeded History Messages: ${historyToInclude.size}
            Memory Anchor Size: ${fullLtm.length} chars (${activeLtmFacts.size} discrete facts)
            Conversation Continuity Note: ${conversationDigest.text.length} chars
        """.trimIndent()
    )

    cachedSystemPrompt = staticSystemPrompt
    cachedTemperature = temp
    cachedTopK = topK
    cachedTopP = topP
    cachedMaxTokens = maxTokensTotal

    gemmaInference.resetConversation(
        temperature = temp,
        maxTokens = maxTokensTotal,
        topK = topK,
        topP = topP,
        minP = minP,
        repeatPenalty = repeatPenalty,
        systemInstruction = seededSystemPrompt
    )
    inferenceSessionId = sessionId
    // The active user turn is sent after the system seed. Count it only when generation completes.
    // `totalEstimatedTokens` includes it for diagnostics and budget planning, so using that here
    // would count the same input again in the successful-turn accounting below.
    sessionWarmTokens[sessionId] = ConversationBudgetPolicy.warmTokenCount(
        runtimeTokenCount = gemmaInference.currentConversationTokenCount(),
        estimatedTokenCount = gemmaInference.estimateTokens(seededSystemPrompt)
    )
    return activeTurnPreview
}

internal fun ChatViewModel.retriggerInference(
    text: String,
    imageUri: String?,
    audioUri: String?,
    currentMsgId: String? = null,
    documentName: String? = null,
    documentText: String? = null
) {
    val sessionId = currentSessionId ?: return
    val assistantMessageId = UUID.randomUUID().toString()
    _isGenerating.value = true
    inferenceJob?.cancel()

    inferenceJob = viewModelScope.launch {
        var assistantResponsePersisted = false
        try {
            var turnText = text
            var modelAudioUri = audioUri
            val recordedAudioUri = modelAudioUri
            val isRecordedVoiceNote = recordedAudioUri != null && turnText.isBlank()
            if (isRecordedVoiceNote) {
                _streamingMessage.value = ChatMessage(
                    id = assistantMessageId,
                    role = MessageRole.ASSISTANT,
                    text = "Transcribing voice note on device…",
                    isStreaming = true,
                    isThinking = true
                )
                val transcript = recordedAudioTranscriber.transcribe(requireNotNull(recordedAudioUri))
                if (!transcript.isNullOrBlank()) {
                    turnText = transcript
                    modelAudioUri = null
                    currentMsgId?.let { repository.updateMessageText(sessionId, it, transcript) }
                    if (repository.getSessionById(sessionId)?.title == "Media Message") {
                        val title = transcript.take(30) + if (transcript.length > 30) "..." else ""
                        repository.updateSessionTitle(sessionId, title)
                    }
                    android.util.Log.i("InferenceOperations", "Recorded voice note transcribed on device")
                }
                _streamingMessage.value = ChatMessage(
                    id = assistantMessageId,
                    role = MessageRole.ASSISTANT,
                    text = if (turnText.isNotBlank()) {
                        "Voice note transcribed. Preparing a response…"
                    } else {
                        "Preparing the voice note…"
                    },
                    isStreaming = true,
                    isThinking = true
                )
            }

            // PERF: Move heavy processing to a background thread to keep UI thread idle for drawing
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val retrievalBudget = ExtendedContextBudget.forTokenCapacity(gemmaInference.currentMaxTokens)
            val episodicScanLimit = ConversationBudgetPolicy.historyScanLimit(
                gemmaInference.currentMaxTokens,
                baselineLimit = 80
            )
            val allRecentChrono = repository.getRecentMessages(sessionId, episodicScanLimit)
            val retrievalQuery = com.birkneo.Renai.ai.ContextualRetrievalQuery.build(
                currentQuery = turnText,
                recentMessagesChronological = allRecentChrono,
                excludeMessageId = currentMsgId
            )
            
            // 1. Extended RAG Pre-pass (Discrete LtmFactEntity rows + Episodic Chat History + Optional Workspace Code Context)
            // Computed OUTSIDE the engine lock so the AI engine remains free while doing retrieval.
            val activeLtmFacts = repository.getActiveLtmFacts(sessionId, embeddingInference::embedDocumentForLtm)
            val relevantLtmFragments = if (activeLtmFacts.isNotEmpty() && turnText.isNotBlank()) {
                val rankedFacts = embeddingInference.rankLtmFacts(retrievalQuery, activeLtmFacts, topK = retrievalBudget.ltmFactTopK)
                repository.recordLtmFactAccess(sessionId, rankedFacts.map { it.id })
                rankedFacts.map { it.toTaggedLine() }
            } else emptyList()

            // 1b. Small-to-Big Episodic Chat Recall from older turns outside the recent window
            val episodicCandidates = com.birkneo.Renai.ai.LtmConsolidator.buildEpisodicExchangeChunks(
                allMessagesChronological = allRecentChrono,
                seededMessageCount = 10,
                excludeMsgId = currentMsgId,
                maxSnippetChars = retrievalBudget.episodicMaxSnippetChars
            )
            val relevantEpisodicFragments = if (episodicCandidates.isNotEmpty() && turnText.isNotBlank()) {
                embeddingInference.rankFragments(retrievalQuery, episodicCandidates, topK = retrievalBudget.episodicTopK)
            } else emptyList()

            // 1c. Cross-Workspace Extended RAG (when Workspace is enabled and query references active project files/code)
            val isWorkspaceOn = settingsManager.workspaceEnabled.first()
            val workspaceFiles = _activeProjectFiles.value
            val shouldAttachWorkspaceContext = isWorkspaceOn && workspaceFiles.isNotEmpty() &&
                WorkspaceContextQueryPolicy.shouldRetrieveForTurn(
                    currentQuery = turnText,
                    contextualRetrievalQuery = retrievalQuery,
                    filePaths = workspaceFiles.map { it.path }
                )
            var matchedWorkspaceChunks: List<com.birkneo.Renai.data.workspace.CodeChunk> = emptyList()
            val extendedWorkspaceContext = if (shouldAttachWorkspaceContext) {
                val ragPipeline = com.birkneo.Renai.di.GemmaContainer.getWorkspaceRagPipeline(getApplication())
                matchedWorkspaceChunks = ragPipeline.retrieveExtendedContext(
                    query = retrievalQuery,
                    files = workspaceFiles,
                    topK = retrievalBudget.workspaceTopK,
                    enableParentExpansion = true,
                    maxParentSpanLines = retrievalBudget.workspaceParentSpanLines
                )
                ragPipeline.formatExtendedContext(matchedWorkspaceChunks, maxChars = retrievalBudget.workspaceMaxChars)
            } else ""

            // Serialize against model replacement and temporary Image Studio suspension first,
            // then follow the engine lock order for inference and background memory work.
            modelOperationMutex.withDebugLock("modelOperationMutex", "retriggerInference") {
            gemmaInference.loadMutex.withDebugLock("loadMutex", "retriggerInference") {
                engineMutex.withDebugLock("engineMutex", "retriggerInference") {
                var retryCount = 0
                val maxRetries = 2
                
                try {
                    ModelPersistenceService.updateStatus(getApplication(), true)
                    var success = false
                    while (!success && retryCount <= maxRetries) {
                        try {
                            // Ensure static system prompt is initialized while preserving KV cache across turns
                            val activeTurnPrompt = prepareInferenceForSession(
                                sessionId = sessionId,
                                userInput = turnText,
                                excludeMsgId = currentMsgId,
                                precalculatedRagFragments = relevantLtmFragments,
                                precalculatedEpisodicFragments = relevantEpisodicFragments,
                                precalculatedWorkspaceContext = extendedWorkspaceContext,
                                precalculatedWorkspaceChunks = matchedWorkspaceChunks,
                                attachedDocumentName = documentName,
                                attachedDocumentText = documentText
                            )
                            val session = repository.getSessionById(sessionId)
                            
                            if (modelStatus.value is ModelStatus.Ready) {
                                val isDeepReasoning = session?.isReasoningMode == true
                                _streamingMessage.value = ChatMessage(
                                    id = assistantMessageId,
                                    role = MessageRole.ASSISTANT,
                                    text = "",
                                    isStreaming = true,
                                    isThinking = isDeepReasoning // PROACTIVE: Start in thinking state
                                )

                                val fullResponseAccumulator = StringBuilder()
                                var thoughtTagFound = false
                                var endTagDetected = false
                                var lastUiUpdateTimestamp = 0L
                                val UI_THROTTLE_MS = 32L // ~30 FPS throttle

                                val startTime = System.currentTimeMillis()
                                var firstTokenTime = 0L
                                var tokenCount = 0

                                // Inject dynamic RAG context into the active user turn to keep KV cache warm
                                val customStopTokens = gemmaInference.lastInspectedGgufMetadata?.stopTokens ?: emptyList()

                                gemmaInference.sendMessage(activeTurnPrompt, imageUri, modelAudioUri)?.collect { token ->
                                    if (firstTokenTime == 0L) {
                                        firstTokenTime = System.currentTimeMillis()
                                        updateVitals(firstTokenTime - startTime, 0f)
                                    }
                                    tokenCount++

                                    fullResponseAccumulator.append(token)
                                    var currentFullText = fullResponseAccumulator.toString()
                                    if (customStopTokens.isNotEmpty()) {
                                        for (stopSeq in customStopTokens) {
                                            if (stopSeq.isNotEmpty() && currentFullText.endsWith(stopSeq)) {
                                                currentFullText = currentFullText.removeSuffix(stopSeq)
                                                break
                                            }
                                        }
                                    }
                                    
                                    val THOUGHT_START_REGEX = Regex("(?i)<think>|<thought>|<\\|channel>thought")
                                    val THOUGHT_END_REGEX = Regex("(?i)</think>|</thought>|<channel\\|>")
                                    val hasThoughtStart = currentFullText.contains(THOUGHT_START_REGEX)
                                    val hasThoughtEnd = currentFullText.contains(THOUGHT_END_REGEX)

                                    if (hasThoughtStart && !thoughtTagFound) {
                                        thoughtTagFound = true
                                    }
                                    if (hasThoughtEnd && !endTagDetected) {
                                        endTagDetected = true
                                    }

                                    // UI Update Dispatcher
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiUpdateTimestamp >= UI_THROTTLE_MS || endTagDetected) {
                                        if (isDeepReasoning) {
                                            if (hasThoughtEnd) {
                                                val parts = currentFullText.split(THOUGHT_END_REGEX, limit = 2)
                                                val visibleAnswer = parts.getOrNull(1)?.trimStart() ?: ""
                                                _streamingMessage.update { it?.copy(text = visibleAnswer, isThinking = false) }
                                            } else {
                                                val progressLabel = if (tokenCount > 0) "Thinking ($tokenCount tokens)..." else "Thinking..."
                                                _streamingMessage.update { it?.copy(text = progressLabel, isThinking = true) }
                                            }
                                        } else {
                                            // Reasoning mode disabled: hide internal thinking block from the user
                                            if (hasThoughtStart || hasThoughtEnd) {
                                                if (hasThoughtEnd) {
                                                    val parts = currentFullText.split(THOUGHT_END_REGEX, limit = 2)
                                                    val visibleAnswer = parts.getOrNull(1)?.trimStart() ?: ""
                                                    _streamingMessage.update { it?.copy(text = visibleAnswer, isThinking = false) }
                                                } else {
                                                    _streamingMessage.update { it?.copy(text = "", isThinking = false) }
                                                }
                                            } else {
                                                _streamingMessage.update { it?.copy(text = currentFullText.trimStart(), isThinking = false) }
                                            }
                                        }
                                        lastUiUpdateTimestamp = now
                                    }
                                }
                                
                                var finalFullText = fullResponseAccumulator.toString()
                                val activeStopTokens = gemmaInference.lastInspectedGgufMetadata?.stopTokens ?: emptyList()
                                for (stopSeq in activeStopTokens) {
                                    if (stopSeq.isNotEmpty() && finalFullText.endsWith(stopSeq)) {
                                        finalFullText = finalFullText.removeSuffix(stopSeq)
                                    }
                                }
                                android.util.Log.i(
                                    "InferenceOperations",
                                    "Stream completed with ${finalFullText.length} output characters."
                                )
                                val THOUGHT_END_REGEX = Regex("(?i)</think>|</thought>|<channel\\|>")
                                val THOUGHT_START_REGEX = Regex("(?i)<think>|<thought>|<\\|channel>thought")
                                val finalResponse = if (finalFullText.contains(THOUGHT_END_REGEX)) {
                                    val afterThought = finalFullText.split(THOUGHT_END_REGEX, limit = 2).lastOrNull()?.trim() ?: ""
                                    if (afterThought.isNotBlank()) {
                                        afterThought
                                    } else {
                                        // Fallback: If model concluded thought without post-thought text, surface clean thought content
                                        finalFullText.replace(THOUGHT_START_REGEX, "").replace(THOUGHT_END_REGEX, "").trim()
                                    }
                                } else if (!finalFullText.contains(THOUGHT_START_REGEX)) {
                                    finalFullText.trim()
                                } else {
                                    val stripped = finalFullText.replace(Regex("(?i)<think>[\\s\\S]*$|<thought>[\\s\\S]*$|<\\|channel>thought[\\s\\S]*$"), "").trim()
                                    if (stripped.isNotBlank()) stripped else finalFullText.replace(THOUGHT_START_REGEX, "").trim()
                                }
                                android.util.Log.i("InferenceOperations", "Resolved final response: [$finalResponse]")
                                
                                var finalResponseToSave = finalResponse
                                val isWebBrowsingEnabled = settingsManager.webBrowsingEnabled.first()

                                if (isWebBrowsingEnabled && finalFullText.contains("<action", ignoreCase = true)) {
                                    val parsedAction = com.birkneo.Renai.ai.agent.AgentActionParser.parse(finalFullText)
                                    when (val act = parsedAction.action) {
                                        is com.birkneo.Renai.ai.agent.AgentAction.WebSearch -> {
                                            _streamingMessage.update { it?.copy(text = "Searching web for \"${act.query}\"...", isThinking = true) }
                                            val webManager = com.birkneo.Renai.di.GemmaContainer.getWebBrowsingManager()
                                            val searchResults = webManager.search(act.query, maxResults = 4)
                                            val formattedObs = webManager.formatSearchResultsForModel(act.query, searchResults.getOrDefault(emptyList()))

                                            val followUpPrompt = "[OBSERVATION]\n$formattedObs\n\n[INSTRUCTION]\nSynthesize your complete response to the user based on the web search results above. Include source URLs."
                                            val followUpAccumulator = StringBuilder()
                                            _streamingMessage.update { it?.copy(text = "", isThinking = false) }

                                            gemmaInference.sendMessage(followUpPrompt)?.collect { token ->
                                                tokenCount++
                                                followUpAccumulator.append(token)
                                                val cur = followUpAccumulator.toString()
                                                _streamingMessage.update { it?.copy(text = cur.trimStart()) }
                                            }
                                            val followUpText = followUpAccumulator.toString().trim()
                                            if (followUpText.isNotBlank()) {
                                                finalResponseToSave = followUpText
                                            }
                                        }
                                        is com.birkneo.Renai.ai.agent.AgentAction.FetchWebPage -> {
                                            _streamingMessage.update { it?.copy(text = "Reading web page ${act.url}...", isThinking = true) }
                                            val webManager = com.birkneo.Renai.di.GemmaContainer.getWebBrowsingManager()
                                            val maxWebTokens = settingsManager.maxWebTokens.first()
                                            val pageMarkdown = webManager.fetchPageMarkdown(act.url, maxTokens = maxWebTokens)
                                            val pageContent = pageMarkdown.getOrDefault("[Unable to load web page: ${pageMarkdown.exceptionOrNull()?.message}]")

                                            val followUpPrompt = "[OBSERVATION]\nSource: ${act.url}\n$pageContent\n\n[INSTRUCTION]\nSynthesize your answer based on the web page content above."
                                            val followUpAccumulator = StringBuilder()
                                            _streamingMessage.update { it?.copy(text = "", isThinking = false) }

                                            gemmaInference.sendMessage(followUpPrompt)?.collect { token ->
                                                tokenCount++
                                                followUpAccumulator.append(token)
                                                val cur = followUpAccumulator.toString()
                                                _streamingMessage.update { it?.copy(text = cur.trimStart()) }
                                            }
                                            val followUpText = followUpAccumulator.toString().trim()
                                            if (followUpText.isNotBlank()) {
                                                finalResponseToSave = followUpText
                                            }
                                        }
                                        is com.birkneo.Renai.ai.agent.AgentAction.OpenBrowser -> {
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                openMiniBrowser(act.url)
                                            }
                                            finalResponseToSave = "Opened [${act.url}](${act.url}) in the browser."
                                        }
                                        else -> {
                                            // Normal response
                                        }
                                    }
                                }

                                if (finalResponseToSave.isNotBlank()) {
                                    val endTime = System.currentTimeMillis()
                                    val totalDuration = (endTime - firstTokenTime) / 1000f
                                    val tps = if (totalDuration > 0) tokenCount / totalDuration else 0f
                                    if (totalDuration > 0) {
                                        updateVitals(firstTokenTime - startTime, tps)
                                    }
                                    com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                                        subsystem = "inference",
                                        name = "turn_complete",
                                        message = "Turn completed: $tokenCount tokens, TTFT=${firstTokenTime - startTime}ms, speed=${"%.1f".format(tps)} t/s",
                                        attributes = mapOf(
                                            "sessionId" to sessionId,
                                            "tokens" to tokenCount.toString(),
                                            "ttftMs" to (firstTokenTime - startTime).toString(),
                                            "tps" to "%.2f".format(tps)
                                        )
                                    )

                                    repository.insertMessage(sessionId, ChatMessage(
                                        id = assistantMessageId,
                                        role = MessageRole.ASSISTANT,
                                        text = finalResponseToSave
                                    ))
                                    assistantResponsePersisted = true
                                    success = true

                                    if (settingsManager.ttsAutoSpeak.first()) {
                                        speak(assistantMessageId, finalResponseToSave)
                                    }

                                    val estimatedWarmTokens = (sessionWarmTokens[sessionId] ?: 0) +
                                        gemmaInference.estimateTokens(activeTurnPrompt) + tokenCount
                                    sessionWarmTokens[sessionId] = ConversationBudgetPolicy.warmTokenCount(
                                        runtimeTokenCount = gemmaInference.currentConversationTokenCount(),
                                        estimatedTokenCount = estimatedWarmTokens
                                    )
                                    val count = (sessionMessageCounters[sessionId] ?: 0) + 1
                                    sessionMessageCounters[sessionId] = count
                                    if (count >= 4) {
                                        sessionMessageCounters[sessionId] = 0
                                        generateLongTermMemory(sessionId, allowAfterTurn = true)
                                    }
                                    // Eligibility is determined from persisted messages and the
                                    // digest cursor, so a process restart cannot lose the cadence.
                                    compactConversationContext(sessionId)
                                }
                                return@withDebugLock
                            } else {
                                throw IllegalStateException("AI Engine is not ready.")
                            }
                        } catch (e: Exception) {
                            val isNotAlive = e.message?.contains("not alive", ignoreCase = true) == true
                            val isKvOverflow = e.message?.contains("OUT_OF_RANGE", ignoreCase = true) == true ||
                                e.message?.contains("enqueue all requested tokens", ignoreCase = true) == true ||
                                e.message?.contains("max tokens", ignoreCase = true) == true
                            if ((isNotAlive || isKvOverflow) && retryCount < maxRetries) {
                                cachedSystemPrompt = null
                                sessionWarmTokens.remove(sessionId)
                                retryCount++
                                delay(500)
                            } else throw e
                        }
                    }
                } finally {
                    // A failed or cancelled multimodal turn may already have appended the
                    // user turn or partial assistant output to the engine's KV cache. Do not
                    // mark that conversation warm; the next input must cold-seed it.
                    if (!assistantResponsePersisted) {
                        cachedSystemPrompt = null
                        inferenceSessionId = null
                        sessionWarmTokens.remove(sessionId)
                        android.util.Log.w(
                            "InferenceOperations",
                            "Discarded warm conversation after incomplete turn for session $sessionId"
                        )
                    }
                }
            }
            }
        }
        }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("InferenceOperations", "Inference turn failed for session $sessionId", e)
            if (!assistantResponsePersisted && currentSessionId == sessionId) {
                runCatching {
                    repository.insertMessage(
                        sessionId,
                        ChatMessage(
                            id = assistantMessageId,
                            role = MessageRole.ASSISTANT,
                            text = "[Inference Error: ${e.message ?: e.javaClass.simpleName}]"
                        )
                    )
                }.onFailure { persistError ->
                    android.util.Log.e("InferenceOperations", "Could not persist inference error", persistError)
                }
            }
        } finally {
            if (inferenceJob === kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]) {
                _streamingMessage.value = null
                _isGenerating.value = false
                ModelPersistenceService.updateStatus(getApplication(), false)
            }
        }
    }
}
