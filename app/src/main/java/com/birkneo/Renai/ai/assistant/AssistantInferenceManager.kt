package com.birkneo.Renai.ai.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.birkneo.Renai.ai.ConversationBudgetPolicy
import com.birkneo.Renai.ai.ConversationHistoryWindow
import com.birkneo.Renai.ai.ContextualRetrievalQuery
import com.birkneo.Renai.ai.EmbeddingInference
import com.birkneo.Renai.ai.ExtendedContextBudget
import com.birkneo.Renai.ai.GemmaInference
import com.birkneo.Renai.ai.LtmConsolidator
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.PromptArchitect
import com.birkneo.Renai.ai.agent.AgentAction
import com.birkneo.Renai.ai.agent.AgentActionParser
import com.birkneo.Renai.ai.engine.EngineType
import com.birkneo.Renai.ai.voice.VoiceSttEngine
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.repository.ChatRepository
import com.birkneo.Renai.data.web.WebBrowsingManager
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.util.TtsManager
import com.birkneo.Renai.util.MediaPersistenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Immutable UI state snapshot for the system-wide Digital Assistant Overlay and in-app Assistant Sheet.
 */
data class AssistantUiState(
    val sessionId: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val streamingText: String = "",
    val isGenerating: Boolean = false,
    val isThinking: Boolean = false,
    val statusLabel: String = "Ready",
    val isListening: Boolean = false,
    val micAmplitude: Float = 0f,
    val partialTranscript: String = "",
    val isSpeaking: Boolean = false,
    val autoSpeakEnabled: Boolean = false,
    val screenAppPackage: String? = null,
    val screenContextSummary: String? = null,
    val screenWebUrl: String? = null,
    val capturedScreenshotPath: String? = null,
    val attachScreenContext: Boolean = false,
    val attachScreenshot: Boolean = false,
    val isModelLoaded: Boolean = false,
    val modelLoadingProgress: Float? = null,
    val error: String? = null
)

/**
 * Application-scoped orchestrator for the Digital Assistant Overlay.
 *
 * Key Guarantees:
 * 1. **Decoupled Background Lifecycle**: Runs on a dedicated application `SupervisorJob` scope so
 *    dismissing or minimizing the overlay (`VoiceInteractionSession.onHide()`) NEVER cancels an
 *    active LLM generation.
 * 2. **Foreground Service & WakeLock Protection**: Automatically promotes `ModelPersistenceService`
 *    with a `PARTIAL_WAKE_LOCK` while generating so the Android OS does not throttle or kill
 *    `GemmaInference` while the user is in another foreground app.
 * 3. **Seamless Full-Chat Handoff**: Persists user and assistant turns into `ChatRepository` under
 *    `sessionId` so tapping "Open in Full Chat" (`MainActivity`) immediately opens the exact conversation.
 */
class AssistantInferenceManager(
    context: Context,
    private val gemmaInference: GemmaInference,
    private val embeddingInference: EmbeddingInference,
    private val repository: ChatRepository,
    private val settingsManager: SettingsManager,
    private val voiceSttEngine: VoiceSttEngine,
    private val ttsManager: TtsManager,
    private val webBrowsingManager: WebBrowsingManager
) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    private val _isInAppOverlayVisible = MutableStateFlow(false)
    val isInAppOverlayVisible: StateFlow<Boolean> = _isInAppOverlayVisible.asStateFlow()

    private var activeGenerationJob: Job? = null
    private val generationGate = AssistantGenerationGate()
    private var voiceObserverJob: Job? = null
    private var lastSeededSessionId: String? = null
    private var lastSeededSystemPrompt: String? = null
    private val screenshotCaptureGeneration = AtomicLong(0)

    init {
        appScope.launch {
            voiceSttEngine.partialTranscript.collect { transcript ->
                _uiState.update { state ->
                    if (state.isListening) state.copy(partialTranscript = transcript) else state
                }
            }
        }
        appScope.launch {
            voiceSttEngine.micAmplitude.collect { amp ->
                _uiState.update { state ->
                    if (state.isListening) state.copy(micAmplitude = amp) else state.copy(micAmplitude = 0f)
                }
            }
        }
        appScope.launch {
            ttsManager.isSpeaking.collect { speaking ->
                _uiState.update { it.copy(isSpeaking = speaking) }
            }
        }
        appScope.launch(Dispatchers.IO) {
            val referencedPaths = try {
                repository.getReferencedMediaPaths()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("AssistantInference", "Unable to inspect old screenshot references", error)
                return@launch
            }
            val removed = AssistantScreenshotStorage.cleanupUnreferencedLegacyScreenshots(
                File(appContext.filesDir, "media"),
                referencedPaths
            )
            if (removed > 0) {
                android.util.Log.i("AssistantInference", "Removed $removed unreferenced legacy assistant screenshots")
            }
        }
    }

    fun showInAppOverlay() {
        _isInAppOverlayVisible.value = true
        com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
            subsystem = "assistant",
            name = "overlay_shown",
            message = "In-app assistant overlay opened"
        )
        onOverlayShown(forceNewSession = false)
    }

    fun hideInAppOverlay() {
        _isInAppOverlayVisible.value = false
        onOverlayHidden()
    }

    /**
     * Invoked when the system `VoiceInteractionSession` or in-app overlay becomes visible.
     * If a background generation is already in progress, immediately re-attaches to that active session!
     */
    fun onOverlayShown(forceNewSession: Boolean = false) {
        appScope.launch {
            val autoSpeak = settingsManager.ttsAutoSpeak.first()
            val modelLoaded = gemmaInference.getLoadedModelPath() != null
            _uiState.update {
                it.copy(
                    autoSpeakEnabled = autoSpeak,
                    isModelLoaded = modelLoaded,
                    error = null
                )
            }

            // If currently generating in the background and not forcing a reset, keep showing the active stream
            if (_uiState.value.isGenerating && _uiState.value.sessionId.isNotEmpty() && !forceNewSession) {
                refreshSessionMessages(_uiState.value.sessionId)
                return@launch
            }

            if (forceNewSession || _uiState.value.sessionId.isEmpty()) {
                val newSessionId = UUID.randomUUID().toString()
                val newSession = ChatSession(
                    id = newSessionId,
                    title = "Assistant Overlay",
                    timestamp = System.currentTimeMillis(),
                    isIncognito = false
                )
                withContext(Dispatchers.IO) {
                    repository.insertSession(newSession)
                }
                _uiState.update {
                    it.copy(
                        sessionId = newSessionId,
                        messages = emptyList(),
                        streamingText = "",
                        statusLabel = if (modelLoaded) "Ready" else "Loading AI Engine...",
                        error = null
                    )
                }
            } else {
                refreshSessionMessages(_uiState.value.sessionId)
            }

            if (!modelLoaded) {
                ensureModelReady()
            }
        }
    }

    /**
     * Invoked when the overlay is dismissed or minimized (`onHide()`).
     * Stops active microphone recording so privacy is preserved, but intentionally allows
     * any in-flight LLM generation to complete in the background.
     */
    fun onOverlayHidden() {
        if (_uiState.value.isListening) {
            stopVoiceInput(commitTranscript = false)
        }
        if (_uiState.value.isGenerating) {
            _uiState.update { it.copy(statusLabel = "Generating in background...") }
        }
    }

    fun startNewOverlaySession() {
        stopGeneration()
        ttsManager.stop()
        clearScreenContext()
        lastSeededSessionId = null
        lastSeededSystemPrompt = null
        onOverlayShown(forceNewSession = true)
    }

    fun toggleAutoSpeak() {
        val next = !_uiState.value.autoSpeakEnabled
        _uiState.update { it.copy(autoSpeakEnabled = next) }
        if (!next) {
            ttsManager.stop()
        }
    }

    fun toggleAttachScreenContext() {
        _uiState.update { it.copy(attachScreenContext = !it.attachScreenContext) }
    }

    fun toggleAttachScreenshot() {
        _uiState.update { it.copy(attachScreenshot = !it.attachScreenshot) }
    }

    fun clearScreenContext() {
        screenshotCaptureGeneration.incrementAndGet()
        val previousScreenshot = _uiState.value.capturedScreenshotPath
        _uiState.update {
            it.copy(
                screenAppPackage = null,
                screenContextSummary = null,
                screenWebUrl = null,
                capturedScreenshotPath = null,
                attachScreenContext = false,
                attachScreenshot = false
            )
        }
        previousScreenshot?.let { path ->
            appScope.launch(Dispatchers.IO) { deleteScreenshotIfUnreferenced(path) }
        }
    }

    /**
     * Processes Android `AssistStructure` and `AssistContent` captured from the foreground app
     * when the user long-presses Home/Power or swipes the corner gesture.
     */
    fun onAssistDataCaptured(
        structure: AssistStructure?,
        content: AssistContent?
    ) {
        appScope.launch(Dispatchers.Default) {
            val extracted = extractScreenContext(
                structure = structure,
                content = content,
                maxChars = MAX_SCREEN_CONTEXT_CAPTURE_CHARS
            )
            if (extracted.summaryText.isNotBlank() || extracted.webUrl != null) {
                _uiState.update {
                    it.copy(
                        screenAppPackage = extracted.packageName,
                        screenContextSummary = extracted.summaryText.ifBlank { null },
                        screenWebUrl = extracted.webUrl,
                        attachScreenContext = true
                    )
                }
            }
        }
    }

    /**
     * Persists the foreground screenshot provided by `VoiceInteractionSession.onHandleScreenshot`
     * so multimodal `.litertlm` / vision models can inspect the screen directly.
     */
    fun onScreenshotCaptured(bitmap: Bitmap?) {
        if (bitmap == null) return
        val captureGeneration = screenshotCaptureGeneration.incrementAndGet()
        appScope.launch(Dispatchers.IO) {
            var temporaryFile: File? = null
            var managedPath: String? = null
            try {
                val tempFile = File(appContext.cacheDir, "assistant-screen-${UUID.randomUUID()}.jpg")
                temporaryFile = tempFile
                FileOutputStream(tempFile).use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                        "The screenshot could not be encoded."
                    }
                    output.fd.sync()
                }
                val savedPath = MediaPersistenceManager.persistMedia(
                    appContext,
                    Uri.fromFile(tempFile).toString()
                ) ?: error("The screenshot could not be saved.")
                managedPath = savedPath
                if (captureGeneration != screenshotCaptureGeneration.get()) {
                    deleteScreenshotIfUnreferenced(savedPath)
                    return@launch
                }
                val previousScreenshot = _uiState.value.capturedScreenshotPath
                _uiState.update {
                    it.copy(
                        capturedScreenshotPath = savedPath,
                        attachScreenshot = true,
                        error = null
                    )
                }
                previousScreenshot?.takeIf { it != savedPath }?.let { path ->
                    deleteScreenshotIfUnreferenced(path)
                }
            } catch (cancelled: CancellationException) {
                managedPath?.let { deleteScreenshotIfUnreferenced(it) }
                throw cancelled
            } catch (error: Exception) {
                managedPath?.let { deleteScreenshotIfUnreferenced(it) }
                android.util.Log.w("AssistantInference", "Unable to retain captured assistant screenshot", error)
                _uiState.update {
                    it.copy(error = error.message ?: "The screenshot could not be saved.")
                }
            } finally {
                temporaryFile?.delete()
            }
        }
    }

    private suspend fun deleteScreenshotIfUnreferenced(path: String) {
        val referencedPaths = try {
            repository.getReferencedMediaPaths()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("AssistantInference", "Unable to verify screenshot references before cleanup", error)
            return
        }
        if (path !in referencedPaths) {
            MediaPersistenceManager.deleteMedia(appContext, path)
        }
    }

    /**
     * Ensures the local LLM is loaded into memory even if the user invokes the Digital Assistant
     * after a cold boot without opening `MainActivity` first.
     */
    suspend fun ensureModelReady(): Boolean {
        if (gemmaInference.getLoadedModelPath() != null) {
            _uiState.update { it.copy(isModelLoaded = true, modelLoadingProgress = null) }
            return true
        }

        val configuredPath = settingsManager.modelPath.first()
        val fallbackInternal = File(appContext.filesDir, "model.litertlm")
        val modelsDir = File(appContext.filesDir, "models")
        val firstDownloaded = modelsDir.listFiles()?.firstOrNull {
            it.isFile && (it.name.endsWith(".litertlm", true) || it.name.endsWith(".gguf", true))
        }

        val resolvedPath = when {
            !configuredPath.isNullOrBlank() && File(configuredPath).exists() -> configuredPath
            fallbackInternal.exists() -> fallbackInternal.absolutePath
            firstDownloaded != null -> firstDownloaded.absolutePath
            else -> null
        }

        if (resolvedPath == null) {
            _uiState.update {
                it.copy(
                    isModelLoaded = false,
                    modelLoadingProgress = null,
                    statusLabel = "No Model Loaded",
                    error = "No local AI model found. Open Renai Settings to load a model."
                )
            }
            return false
        }

        _uiState.update {
            it.copy(
                statusLabel = "Loading AI Model...",
                modelLoadingProgress = 0f,
                error = null
            )
        }

        val temperature = settingsManager.temperature.first()
        val maxTokens = settingsManager.maxTokens.first()
        val topK = settingsManager.topK.first()
        val topP = settingsManager.topP.first()
        val minP = settingsManager.minP.first()
        val repeatPenalty = settingsManager.repeatPenalty.first()
        val contextLength = settingsManager.ggufContextLength.first()
        val cpuThreads = settingsManager.cpuThreadCount.first()
        val detectedEngine = EngineType.detectFromPath(resolvedPath)
        val accelerator = if (detectedEngine == EngineType.GGUF) {
            settingsManager.ggufAccelerator.first()
        } else {
            settingsManager.computeAccelerator.first()
        }

        val status = gemmaInference.loadModel(
            modelPathOrUri = resolvedPath,
            temperature = temperature,
            maxTokens = maxTokens,
            topK = topK,
            topP = topP,
            minP = minP,
            repeatPenalty = repeatPenalty,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            accelerator = accelerator
        ) { progress ->
            _uiState.update {
                it.copy(
                    modelLoadingProgress = progress,
                    statusLabel = "Loading Model (${(progress * 100).toInt()}%)..."
                )
            }
        }

        return if (status is ModelStatus.Ready) {
            ModelPersistenceService.start(appContext)
            _uiState.update {
                it.copy(
                    isModelLoaded = true,
                    modelLoadingProgress = null,
                    statusLabel = "Ready",
                    error = null
                )
            }
            true
        } else {
            val errMsg = (status as? ModelStatus.Error)?.message ?: "Failed to initialize AI model."
            _uiState.update {
                it.copy(
                    isModelLoaded = false,
                    modelLoadingProgress = null,
                    statusLabel = "Engine Error",
                    error = errMsg
                )
            }
            false
        }
    }

    /**
     * Starts live voice recognition in the overlay using `VoiceSttEngine`.
     * Automatically submits the spoken query when silence (VAD) is detected.
     */
    fun startVoiceInput() {
        if (_uiState.value.isListening) {
            stopVoiceInput(commitTranscript = true)
            return
        }
        ttsManager.stop()
        _uiState.update {
            it.copy(
                isListening = true,
                partialTranscript = "",
                statusLabel = "Listening...",
                error = null
            )
        }
        voiceSttEngine.startListening(
            onCommitted = { finalSpokenText, fallbackAudioUri ->
                _uiState.update {
                    it.copy(
                        isListening = false,
                        micAmplitude = 0f,
                        partialTranscript = ""
                    )
                }
                if (finalSpokenText.isNotBlank() && fallbackAudioUri == null) {
                    submitPrompt(finalSpokenText)
                } else if (!fallbackAudioUri.isNullOrBlank()) {
                    submitPrompt(
                        promptText = finalSpokenText.ifBlank { "Please listen to this voice recording and respond." },
                        audioUri = fallbackAudioUri
                    )
                } else {
                    _uiState.update { it.copy(statusLabel = "Ready") }
                }
            },
            onMicrophoneError = { message ->
                _uiState.update {
                    it.copy(
                        isListening = false,
                        micAmplitude = 0f,
                        partialTranscript = "",
                        statusLabel = "Microphone unavailable",
                        error = message
                    )
                }
            }
        )
    }

    fun stopVoiceInput(commitTranscript: Boolean = false) {
        if (commitTranscript && voiceSttEngine.forceCommitCurrentSpeech()) {
            return
        }
        val currentPartial = _uiState.value.partialTranscript.trim()
        voiceSttEngine.stopListening()
        _uiState.update {
            it.copy(
                isListening = false,
                micAmplitude = 0f,
                partialTranscript = "",
                statusLabel = "Ready"
            )
        }
        if (commitTranscript && currentPartial.isNotBlank()) {
            submitPrompt(currentPartial)
        }
    }

    /**
     * Launches an asynchronous, background-resilient inference job on `appScope`.
     * Continues running even if the user hides the overlay or switches apps.
     */
    @Synchronized
    fun submitPrompt(
        promptText: String,
        forceIncludeScreenContext: Boolean = false,
        audioUri: String? = null
    ) {
        val trimmed = promptText.trim()
        if (trimmed.isEmpty() && audioUri == null) return
        val generationTicket = generationGate.begin()

        if (_uiState.value.isListening) {
            voiceSttEngine.stopListening()
        }
        ttsManager.stop()
        activeGenerationJob?.cancel()

        val generationJob = appScope.launch(start = CoroutineStart.LAZY) {
            if (!generationGate.isCurrent(generationTicket)) return@launch
            val stateSnapshot = _uiState.value
            val sessionId = if (stateSnapshot.sessionId.isNotEmpty()) {
                stateSnapshot.sessionId
            } else {
                val createdId = UUID.randomUUID().toString()
                withContext(Dispatchers.IO) {
                    repository.insertSession(
                        ChatSession(
                            id = createdId,
                            title = trimmed.take(36).ifBlank { "Assistant Overlay" },
                            timestamp = System.currentTimeMillis(),
                            isIncognito = false
                        )
                    )
                }
                _uiState.update { it.copy(sessionId = createdId) }
                createdId
            }

            val includeScreen = forceIncludeScreenContext || stateSnapshot.attachScreenContext
            val includeImage = stateSnapshot.attachScreenshot && !stateSnapshot.capturedScreenshotPath.isNullOrBlank()
            val imagePath = if (includeImage) stateSnapshot.capturedScreenshotPath else null

            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = MessageRole.USER,
                text = trimmed,
                imageUri = imagePath,
                audioUri = audioUri
            )

            withContext(Dispatchers.IO) {
                repository.insertMessage(sessionId, userMsg)
                val existingSession = repository.getSessionById(sessionId)
                if (existingSession == null) {
                    repository.insertSession(
                        ChatSession(
                            id = sessionId,
                            title = trimmed.take(36).ifBlank { "Assistant Overlay" },
                            timestamp = System.currentTimeMillis(),
                            isIncognito = false
                        )
                    )
                } else if (existingSession.title == "Assistant Overlay" || existingSession.title == "New Chat") {
                    repository.updateSessionTitle(sessionId, trimmed.take(38))
                }
            }

            refreshSessionMessages(sessionId)

            _uiState.update {
                it.copy(
                    isGenerating = true,
                    isThinking = true,
                    streamingText = "",
                    statusLabel = "Thinking...",
                    error = null
                )
            }

            // Promote foreground service + PARTIAL_WAKE_LOCK so background execution is guaranteed
            ModelPersistenceService.updateStatus(
                context = appContext,
                isGenerating = true,
                statusTitle = "Renai Assistant Generating...",
                statusSubtitle = trimmed.take(64),
                sessionId = sessionId
            )

            try {
                if (!ensureModelReady()) {
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            isThinking = false,
                            statusLabel = "Model Not Loaded"
                        )
                    }
                    return@launch
                }

                // 1. Hybrid RAG Pre-pass (outside loadMutex)
                val maxTokensTotal = gemmaInference.currentMaxTokens
                val retrievalBudget = ExtendedContextBudget.forTokenCapacity(maxTokensTotal)
                val recentChrono = repository.getRecentMessages(
                    sessionId,
                    ConversationBudgetPolicy.historyScanLimit(maxTokensTotal, baselineLimit = 40)
                )
                val retrievalQuery = ContextualRetrievalQuery.build(
                    currentQuery = trimmed,
                    recentMessagesChronological = recentChrono,
                    excludeMessageId = userMsg.id
                )
                val activeLtmFacts = repository.getActiveLtmFacts(sessionId, embeddingInference::embedDocumentForLtm)
                val relevantLtmFragments = if (activeLtmFacts.isNotEmpty() && trimmed.isNotBlank()) {
                    val ranked = embeddingInference.rankLtmFacts(
                        retrievalQuery,
                        activeLtmFacts,
                        topK = retrievalBudget.ltmFactTopK
                    )
                    repository.recordLtmFactAccess(sessionId, ranked.map { it.id })
                    ranked.map { it.toTaggedLine() }
                } else emptyList()

                val episodicCandidates = LtmConsolidator.buildEpisodicExchangeChunks(
                    allMessagesChronological = recentChrono,
                    seededMessageCount = 8,
                    excludeMsgId = userMsg.id,
                    maxSnippetChars = retrievalBudget.episodicMaxSnippetChars
                )
                val episodicFragments = if (episodicCandidates.isNotEmpty() && trimmed.isNotBlank()) {
                    embeddingInference.rankFragments(
                        retrievalQuery,
                        episodicCandidates,
                        topK = retrievalBudget.episodicTopK
                    )
                } else emptyList()

                val screenContextBlock = if (includeScreen && !stateSnapshot.screenContextSummary.isNullOrBlank()) {
                    buildString {
                        append("[FOREGROUND SCREEN CONTEXT")
                        if (!stateSnapshot.screenAppPackage.isNullOrBlank()) {
                            append(" (${stateSnapshot.screenAppPackage})")
                        }
                        append("]\n")
                        if (!stateSnapshot.screenWebUrl.isNullOrBlank()) {
                            append("URL: ").append(stateSnapshot.screenWebUrl).append("\n")
                        }
                        append(stateSnapshot.screenContextSummary.take(retrievalBudget.assistantScreenContextMaxChars))
                    }
                } else ""

                // 2. Acquire Engine Lock (strict lock discipline: gemmaInference.loadMutex)
                gemmaInference.loadMutex.withLock {
                    val temp = settingsManager.temperature.first()
                    val topK = settingsManager.topK.first()
                    val topP = settingsManager.topP.first()
                    val minP = settingsManager.minP.first()
                    val repeatPenalty = settingsManager.repeatPenalty.first()
                    val isWebEnabled = settingsManager.webBrowsingEnabled.first()
                    val customPersona = settingsManager.customInstructions.first()

                    val session = repository.getSessionById(sessionId)
                    val conversationDigest = repository.getConversationDigest(sessionId)
                    val staticSystemPrompt = PromptArchitect.constructStaticSystemPrompt(
                        session = session,
                        persona = customPersona,
                        conversationDigest = conversationDigest.text,
                        webBrowsingEnabled = isWebEnabled
                    )
                    val maxGenTokens = ConversationBudgetPolicy.generationReserve(
                        contextLimit = maxTokensTotal,
                        configuredGenerationTokens = maxTokensTotal,
                        isGguf = gemmaInference.getActiveEngineType() == com.birkneo.Renai.ai.engine.EngineType.GGUF
                    )
                    val inputContextLimit = ConversationBudgetPolicy.inputTokenLimit(maxTokensTotal, maxGenTokens)
                    val historySectionPrefix = "\n\nRECENT CONVERSATION HISTORY:\n"
                    val minimumTurnTokens = gemmaInference.estimateTokens(
                        PromptArchitect.constructUserTurnPrompt(
                            userInput = trimmed,
                            isReasoningMode = session?.isReasoningMode ?: false
                        )
                    )
                    val coldTurnBudget = ConversationBudgetPolicy.coldTurnTokenBudget(
                        inputLimit = inputContextLimit,
                        staticPromptTokens = gemmaInference.estimateTokens(staticSystemPrompt),
                        historySectionTokens = gemmaInference.estimateTokens(historySectionPrefix),
                        minimumTurnTokens = minimumTurnTokens
                    )
                    val warmCandidate = lastSeededSessionId == sessionId &&
                        lastSeededSystemPrompt == staticSystemPrompt &&
                        gemmaInference.isConversationActive()
                    val currentWarmTokens = ConversationBudgetPolicy.warmTokenCount(
                        runtimeTokenCount = gemmaInference.currentConversationTokenCount(),
                        estimatedTokenCount = 0
                    )

                    fun buildActiveTurn(maxTokens: Int) = PromptArchitect.constructUserTurnPrompt(
                        userInput = trimmed,
                        relevantLtmFragments = relevantLtmFragments,
                        episodicRecallFragments = episodicFragments,
                        extendedWorkspaceContext = screenContextBlock,
                        isReasoningMode = session?.isReasoningMode ?: false,
                        maxTokens = maxTokens,
                        estimateTokens = gemmaInference::estimateTokens
                    )

                    var activeTurnPrompt = buildActiveTurn(
                        if (warmCandidate) ConversationBudgetPolicy.remainingTurnTokenBudget(inputContextLimit, currentWarmTokens)
                        else coldTurnBudget
                    )
                    val hasWarmHeadroom = ConversationBudgetPolicy.hasHeadroom(
                        currentTokens = currentWarmTokens,
                        nextTurnTokens = gemmaInference.estimateTokens(activeTurnPrompt),
                        generationReserve = maxGenTokens,
                        contextLimit = maxTokensTotal
                    )
                    val needsReseed = !warmCandidate || !hasWarmHeadroom
                    if (warmCandidate && needsReseed) activeTurnPrompt = buildActiveTurn(coldTurnBudget)

                    if (needsReseed) {
                        val baseTokens = gemmaInference.estimateTokens(staticSystemPrompt + historySectionPrefix) +
                            gemmaInference.estimateTokens(activeTurnPrompt)
                        val historyBudget = (inputContextLimit - baseTokens).coerceAtLeast(0)
                        val historyLines = ConversationHistoryWindow.selectMostRecent(
                            chronologicalMessages = recentChrono.filter { it.id != userMsg.id },
                            tokenBudget = historyBudget,
                            estimateTokens = gemmaInference::estimateTokens
                        ).joinToString("\n")

                        val seededPrompt = PromptArchitect.constructStaticSystemPrompt(
                            session = session,
                            persona = customPersona,
                            seedHistoryText = historyLines,
                            conversationDigest = conversationDigest.text,
                            webBrowsingEnabled = isWebEnabled
                        )

                        gemmaInference.resetConversation(
                            temperature = temp,
                            maxTokens = maxTokensTotal,
                            topK = topK,
                            topP = topP,
                            minP = minP,
                            repeatPenalty = repeatPenalty,
                            systemInstruction = seededPrompt
                        )
                        lastSeededSessionId = sessionId
                        lastSeededSystemPrompt = staticSystemPrompt
                    }

                    val accumulator = StringBuilder()
                    val customStopTokens = gemmaInference.lastInspectedGgufMetadata?.stopTokens ?: emptyList()
                    val thoughtStartRegex = Regex("(?i)<think>|<thought>|<\\|channel>thought")
                    val thoughtEndRegex = Regex("(?i)</think>|</thought>|<channel\\|>")
                    var lastUiUpdateMs = 0L

                    gemmaInference.sendMessage(activeTurnPrompt, imagePath, audioUri)?.collect { token ->
                        accumulator.append(token)
                        var currentText = accumulator.toString()
                        for (stopSeq in customStopTokens) {
                            if (stopSeq.isNotEmpty() && currentText.endsWith(stopSeq)) {
                                currentText = currentText.removeSuffix(stopSeq)
                                break
                            }
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdateMs >= 32L) {
                            val hasThoughtStart = currentText.contains(thoughtStartRegex)
                            val hasThoughtEnd = currentText.contains(thoughtEndRegex)
                            if (hasThoughtStart && !hasThoughtEnd) {
                                _uiState.update {
                                    it.copy(
                                        isThinking = true,
                                        statusLabel = "Reasoning...",
                                        streamingText = ""
                                    )
                                }
                            } else {
                                val visible = if (hasThoughtEnd) {
                                    currentText.split(thoughtEndRegex, limit = 2).lastOrNull()?.trimStart() ?: ""
                                } else {
                                    currentText.trimStart()
                                }
                                _uiState.update {
                                    it.copy(
                                        isThinking = false,
                                        statusLabel = "Responding...",
                                        streamingText = visible
                                    )
                                }
                            }
                            lastUiUpdateMs = now
                        }
                    }

                    var finalFullText = accumulator.toString()
                    for (stopSeq in customStopTokens) {
                        if (stopSeq.isNotEmpty() && finalFullText.endsWith(stopSeq)) {
                            finalFullText = finalFullText.removeSuffix(stopSeq)
                        }
                    }

                    var cleanResponse = if (finalFullText.contains(thoughtEndRegex)) {
                        val after = finalFullText.split(thoughtEndRegex, limit = 2).lastOrNull()?.trim() ?: ""
                        after.ifBlank {
                            finalFullText.replace(thoughtStartRegex, "").replace(thoughtEndRegex, "").trim()
                        }
                    } else {
                        finalFullText.replace(thoughtStartRegex, "").trim()
                    }

                    // 3. Optional Web Tool Execution Loop
                    if (isWebEnabled && finalFullText.contains("<action", ignoreCase = true)) {
                        val parsedAction = AgentActionParser.parse(finalFullText)
                        when (val act = parsedAction.action) {
                            is AgentAction.WebSearch -> {
                                _uiState.update {
                                    it.copy(
                                        isThinking = true,
                                        statusLabel = "Searching web: \"${act.query}\"...",
                                        streamingText = "Searching the web for \"${act.query}\"..."
                                    )
                                }
                                val results = webBrowsingManager.search(act.query, maxResults = 4)
                                val obs = webBrowsingManager.formatSearchResultsForModel(
                                    act.query,
                                    results.getOrDefault(emptyList())
                                )
                                val followUpPrompt = "[OBSERVATION]\n$obs\n\n[INSTRUCTION]\nSynthesize a concise, helpful answer based on the web search results above. Include source URLs."
                                val followUpAcc = StringBuilder()
                                gemmaInference.sendMessage(followUpPrompt)?.collect { token ->
                                    followUpAcc.append(token)
                                    _uiState.update {
                                        it.copy(
                                            isThinking = false,
                                            statusLabel = "Synthesizing...",
                                            streamingText = followUpAcc.toString().trimStart()
                                        )
                                    }
                                }
                                val synthesized = followUpAcc.toString().trim()
                                if (synthesized.isNotBlank()) {
                                    cleanResponse = synthesized
                                }
                            }
                            is AgentAction.FetchWebPage -> {
                                _uiState.update {
                                    it.copy(
                                        isThinking = true,
                                        statusLabel = "Reading ${act.url}...",
                                        streamingText = "Reading web page..."
                                    )
                                }
                                val maxWebTokens = settingsManager.maxWebTokens.first()
                                val pageMd = webBrowsingManager.fetchPageMarkdown(act.url, maxTokens = maxWebTokens)
                                val content = pageMd.getOrDefault("[Unable to load web page]")
                                val followUpPrompt = "[OBSERVATION]\nSource: ${act.url}\n$content\n\n[INSTRUCTION]\nSynthesize a concise answer based on the page content above."
                                val followUpAcc = StringBuilder()
                                gemmaInference.sendMessage(followUpPrompt)?.collect { token ->
                                    followUpAcc.append(token)
                                    _uiState.update {
                                        it.copy(
                                            isThinking = false,
                                            statusLabel = "Synthesizing...",
                                            streamingText = followUpAcc.toString().trimStart()
                                        )
                                    }
                                }
                                val synthesized = followUpAcc.toString().trim()
                                if (synthesized.isNotBlank()) {
                                    cleanResponse = synthesized
                                }
                            }
                            else -> Unit
                        }
                    }

                    if (cleanResponse.isNotBlank()) {
                        val assistantMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = MessageRole.ASSISTANT,
                            text = cleanResponse
                        )
                        withContext(Dispatchers.IO) {
                            repository.insertMessage(sessionId, assistantMsg)
                        }
                        refreshSessionMessages(sessionId)

                        if (_uiState.value.autoSpeakEnabled) {
                            ttsManager.speak(cleanResponse)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        error = e.message ?: "Inference failed.",
                        statusLabel = "Error"
                    )
                }
            } finally {
                synchronized(this@AssistantInferenceManager) {
                    if (generationGate.isCurrent(generationTicket)) {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                isThinking = false,
                                streamingText = "",
                                statusLabel = "Ready"
                            )
                        }
                        ModelPersistenceService.updateStatus(
                            context = appContext,
                            isGenerating = false,
                            sessionId = _uiState.value.sessionId.ifBlank { null }
                        )
                    }
                }
            }
        }
        activeGenerationJob = generationJob
        generationJob.start()
    }

    @Synchronized
    fun stopGeneration() {
        generationGate.invalidate()
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _uiState.update {
            it.copy(
                isGenerating = false,
                isThinking = false,
                streamingText = "",
                statusLabel = "Ready"
            )
        }
        ModelPersistenceService.updateStatus(appContext, isGenerating = false)
    }

    fun speakMessage(text: String) {
        if (_uiState.value.isSpeaking) {
            ttsManager.stop()
        } else {
            ttsManager.speak(text)
        }
    }

    private suspend fun refreshSessionMessages(sessionId: String) {
        val recent = withContext(Dispatchers.IO) {
            repository.getRecentMessages(sessionId, 30)
        }
        _uiState.update { it.copy(messages = recent) }
    }

    data class ExtractedScreenContext(
        val packageName: String?,
        val summaryText: String,
        val webUrl: String?
    )

    companion object {
        private const val MAX_SCREEN_CONTEXT_CAPTURE_CHARS = 6_000

        /** Collects visible, meaningful text nodes within a bounded character allowance. */
        fun extractScreenContext(
            structure: AssistStructure?,
            content: AssistContent?,
            maxChars: Int = MAX_SCREEN_CONTEXT_CAPTURE_CHARS
        ): ExtractedScreenContext {
            val boundedMaxChars = maxChars.coerceIn(0, MAX_SCREEN_CONTEXT_CAPTURE_CHARS)
            val webUrl = AssistantScreenPrivacy.stripUrlQueryAndFragment(content?.webUri?.toString())
            if (structure == null) {
                return ExtractedScreenContext(
                    packageName = null,
                    summaryText = "",
                    webUrl = webUrl
                )
            }

            val collectedLines = LinkedHashSet<String>()
            var totalChars = 0
            val pkgName = structure.activityComponent?.packageName

            val windowCount = structure.windowNodeCount
            for (i in 0 until windowCount) {
                val windowNode = structure.getWindowNodeAt(i)
                val windowTitle = windowNode.title?.toString()?.trim()
                if (!windowTitle.isNullOrBlank() && windowTitle.length > 1) {
                    collectedLines.add("Window: $windowTitle")
                    totalChars += windowTitle.length
                }
                val rootNode = windowNode.rootViewNode
                if (rootNode != null) {
                    traverseViewNode(rootNode, collectedLines, boundedMaxChars) { currentLen ->
                        totalChars += currentLen
                        totalChars < boundedMaxChars
                    }
                }
                if (totalChars >= boundedMaxChars) break
            }

            return ExtractedScreenContext(
                packageName = pkgName,
                summaryText = collectedLines.joinToString("\n").take(boundedMaxChars),
                webUrl = webUrl
            )
        }

        private fun traverseViewNode(
            node: AssistStructure.ViewNode,
            collector: MutableSet<String>,
            maxChars: Int,
            onAddAndCheckContinue: (Int) -> Boolean
        ) {
            if (node.visibility != android.view.View.VISIBLE ||
                node.isAssistBlocked ||
                AssistantScreenPrivacy.isSensitiveInput(node.inputType, node.autofillHints)
            ) return

            val text = node.text?.toString()?.trim()
            val contentDesc = node.contentDescription?.toString()?.trim()
            val candidate = when {
                !text.isNullOrBlank() && text.length >= 2 -> text
                !contentDesc.isNullOrBlank() && contentDesc.length >= 3 -> contentDesc
                else -> null
            }

            if (candidate != null && collector.add(candidate)) {
                if (!onAddAndCheckContinue(candidate.length)) return
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChildAt(i) ?: continue
                traverseViewNode(child, collector, maxChars, onAddAndCheckContinue)
            }
        }
    }
}
