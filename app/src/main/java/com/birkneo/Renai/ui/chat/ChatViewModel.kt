package com.birkneo.Renai.ui.chat

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.HFModel
import com.birkneo.Renai.ai.HFModelUIState
import com.birkneo.Renai.ai.assistant.AssistantScreenshotStorage
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.ai.LocalModelAssessment
import com.birkneo.Renai.ai.LocalModelAssessmentState
import com.birkneo.Renai.ai.LocalModelCheckResult
import com.birkneo.Renai.ai.images.LocalImageGenerator
import com.birkneo.Renai.ai.images.LocalImageGenerationState
import com.birkneo.Renai.ai.voice.RecordedAudioTranscriber
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.ExternalShareContent
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.TextDocumentAttachment
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.search.ConversationSearchMatch
import com.birkneo.Renai.debug.withDebugLock
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.isolates.SessionSortOrder
import com.birkneo.Renai.ui.mascot.DreadmireSpriteSheetCache
import com.birkneo.Renai.ui.startup.AppStartupPhase
import com.birkneo.Renai.ui.startup.AppStartupPolicy
import com.birkneo.Renai.ui.startup.AppStartupState
import com.birkneo.Renai.ui.startup.StartupUiTarget
import com.birkneo.Renai.util.HuggingFaceClient
import com.birkneo.Renai.util.AppLockThrottlePolicy
import com.birkneo.Renai.util.AppLockUnlockResult
import com.birkneo.Renai.util.MediaPersistenceManager
import com.birkneo.Renai.util.LocalTextDocumentReader
import com.birkneo.Renai.util.ModelFileStoragePolicy
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collect
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    internal val gemmaInference = GemmaContainer.getGemmaInference(application)
    internal val embeddingInference = GemmaContainer.getEmbeddingInference(application)
    internal val settingsManager = GemmaContainer.getSettingsManager(application)
    internal val repository = GemmaContainer.getChatRepository(application)
    internal val audioRecorder = GemmaContainer.getAudioRecorder(application)
    internal val recordedAudioTranscriber = RecordedAudioTranscriber(application)
    internal val ttsManager = GemmaContainer.getTtsManager(application)
    internal val voiceSttEngine = GemmaContainer.getVoiceSttEngine(application)
    internal val localImageGenerator: LocalImageGenerator = GemmaContainer.getLocalImageGenerator(application)
    val localImageGenerationState: StateFlow<LocalImageGenerationState> = localImageGenerator.state

    internal val _currentSessionIdFlow = MutableStateFlow<String?>(null)
    internal val _streamingMessage = MutableStateFlow<ChatMessage?>(null)
    val streamingMessage: StateFlow<ChatMessage?> = _streamingMessage.asStateFlow()

    // OPTIMIZATION: Separate DB messages from the transient streaming message.
    // This prevents the entire message list from re-calculating on every incoming token.
    // We also reverse the list here once to avoid .asReversed() churn in the UI.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val dbMessages: StateFlow<List<ChatMessage>> = _currentSessionIdFlow
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList())
            else repository.getMessagesForSession(sessionId)
        }
        .map { it.asReversed() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    internal val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.NotLoaded)
    val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()
    internal val modelOperationGeneration = AtomicLong(0L)
    internal val modelOperationMutex = Mutex()

    private val _startupState = MutableStateFlow(AppStartupState())
    val startupState: StateFlow<AppStartupState> = _startupState.asStateFlow()
    private val uiTargetRenderTicks = MutableStateFlow<Map<StartupUiTarget, Long>>(emptyMap())
    private val postModelFramesSettledSignal = MutableStateFlow(0L)

    fun notifyStartupUiSettled(target: StartupUiTarget) {
        uiTargetRenderTicks.update { current ->
            current + (target to ((current[target] ?: 0L) + 1L))
        }
    }

    fun notifyPostModelFramesSettled() {
        postModelFramesSettledSignal.update { it + 1L }
    }

    internal val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    internal val _isSendingMessage = MutableStateFlow(false)
    val isSendingMessage: StateFlow<Boolean> = _isSendingMessage.asStateFlow()

    internal val _messageSendError = MutableStateFlow<String?>(null)
    val messageSendError: StateFlow<String?> = _messageSendError.asStateFlow()

    internal val _pendingExternalShare = MutableStateFlow<PendingExternalShare?>(null)
    val pendingExternalShare: StateFlow<PendingExternalShare?> = _pendingExternalShare.asStateFlow()
    private val externalShareGeneration = AtomicLong(0L)

    internal val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    internal val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    val isNpuSupported: Boolean = gemmaInference.isNpuSupported()

    internal val _isTransientUnlock = MutableStateFlow(false)
    val isTransientUnlock: StateFlow<Boolean> = _isTransientUnlock.asStateFlow()

    internal val _pendingIncognitoChat = MutableStateFlow(false)
    val pendingIncognitoChat: StateFlow<Boolean> = _pendingIncognitoChat.asStateFlow()

    val recordingAmplitude: StateFlow<Float> = audioRecorder.amplitude
        .stateIn(viewModelScope, SharingStarted.Lazily, 0f)

    val isSpeaking: StateFlow<Boolean> = ttsManager.isSpeaking
        .stateIn(viewModelScope, SharingStarted.Lazily, false)

    val isTtsSynthesizing: StateFlow<Boolean> = ttsManager.isSynthesizing
        .stateIn(viewModelScope, SharingStarted.Lazily, false)

    val ttsAmplitude: StateFlow<Float> = ttsManager.speechAmplitude
        .stateIn(viewModelScope, SharingStarted.Lazily, 0f)

    val ttsModelStatus: StateFlow<com.birkneo.Renai.ai.tts.NeuralTtsModelStatus> = ttsManager.modelStatus
        .stateIn(viewModelScope, SharingStarted.Lazily, com.birkneo.Renai.ai.tts.NeuralTtsModelStatus.NotDownloaded)

    val ttsEngineLabel: StateFlow<String> = ttsManager.activeEngineLabel
        .stateIn(viewModelScope, SharingStarted.Lazily, "Kokoro-82M Neural")

    internal val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    // Conversational Voice Mode (Voice-to-Voice Call) StateFlows
    internal val _isVoiceCallActive = MutableStateFlow(false)
    val isVoiceCallActive: StateFlow<Boolean> = _isVoiceCallActive.asStateFlow()

    internal val _voiceCallState = MutableStateFlow(VoiceCallState.IDLE)
    val voiceCallState: StateFlow<VoiceCallState> = _voiceCallState.asStateFlow()

    internal val _voiceCallSeconds = MutableStateFlow(0L)
    val voiceCallSeconds: StateFlow<Long> = _voiceCallSeconds.asStateFlow()

    internal val _voiceCallUserSubtitle = MutableStateFlow("")
    val voiceCallUserSubtitle: StateFlow<String> = _voiceCallUserSubtitle.asStateFlow()

    internal val _voiceCallAiSubtitle = MutableStateFlow("")
    val voiceCallAiSubtitle: StateFlow<String> = _voiceCallAiSubtitle.asStateFlow()

    internal val _isVoiceCallMuted = MutableStateFlow(false)
    val isVoiceCallMuted: StateFlow<Boolean> = _isVoiceCallMuted.asStateFlow()

    internal val _voiceCallMemoryTelemetry = MutableStateFlow(VoiceCallMemoryTelemetry())
    val voiceCallMemoryTelemetry: StateFlow<VoiceCallMemoryTelemetry> = _voiceCallMemoryTelemetry.asStateFlow()

    val voiceSttPartialTranscript: StateFlow<String> = voiceSttEngine.partialTranscript
        .stateIn(viewModelScope, SharingStarted.Lazily, "")

    val voiceSttMicAmplitude: StateFlow<Float> = voiceSttEngine.micAmplitude
        .stateIn(viewModelScope, SharingStarted.Lazily, 0f)

    internal var voiceCallTimerJob: Job? = null
    internal var voiceCallTurnJob: Job? = null

    val sessions: StateFlow<List<ChatSession>> = repository.getAllSessionsFlow()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val messageSearchMatches: StateFlow<Map<String, ConversationSearchMatch>> = combine(_searchQuery, sessions) { query, _ ->
        query.trim()
    }
        .flatMapLatest { query ->
            if (query.length < 2) kotlinx.coroutines.flow.flowOf(emptyMap())
            else flow {
                emit(emptyMap())
                delay(180)
                emitAll(repository.getMessageSearchMatches(query))
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val searchMatchPreviews: StateFlow<Map<String, ConversationSearchMatch>> = messageSearchMatches

    private val _pendingMessageNavigation = MutableStateFlow<PendingMessageNavigation?>(null)
    val pendingMessageNavigation: StateFlow<PendingMessageNavigation?> = _pendingMessageNavigation.asStateFlow()

    private val _sortOrder = MutableStateFlow(SessionSortOrder.DATE_NEWEST)
    val sortOrder: StateFlow<SessionSortOrder> = _sortOrder.asStateFlow()

    /**
     * OPTIMIZATION: Filtering and Sorting moved to ViewModel to ensure the UI 
     * receives a pre-processed list, preventing jank on the main thread during 
     * rapid search or scroll.
     */
    val filteredSessions: StateFlow<List<ChatSession>> = combine(
        sessions, _searchQuery, _sortOrder, messageSearchMatches
    ) { sessionsList, query, order, messageMatches ->
        if (query.isBlank()) {
            sortSessions(sessionsList, order)
        } else {
            val normalizedQuery = query.trim()
            val filtered = sessionsList.filter { session ->
                session.title.contains(normalizedQuery, ignoreCase = true) || session.id in messageMatches
            }
            sortSessions(filtered, order)
        }
    }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun sortSessions(list: List<ChatSession>, order: SessionSortOrder): List<ChatSession> {
        return when (order) {
            SessionSortOrder.DATE_NEWEST -> list.sortedByDescending { it.timestamp }
            SessionSortOrder.DATE_OLDEST -> list.sortedBy { it.timestamp }
            SessionSortOrder.NAME -> list.sortedBy { it.title }
            SessionSortOrder.FAVORITES -> list.sortedByDescending { it.isFavorite }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun requestMessageNavigation(sessionId: String, messageId: String) {
        _pendingMessageNavigation.value = PendingMessageNavigation(sessionId, messageId)
    }

    fun clearMessageNavigation(target: PendingMessageNavigation) {
        if (_pendingMessageNavigation.value == target) _pendingMessageNavigation.value = null
    }

    fun clearMessageNavigationForSession(sessionId: String) {
        if (_pendingMessageNavigation.value?.sessionId == sessionId) {
            _pendingMessageNavigation.value = null
        }
    }

    fun setSortOrder(order: SessionSortOrder) {
        _sortOrder.value = order
    }

    internal var currentSessionId: String? = null
    internal val sessionSelectionGeneration = AtomicLong(0L)
    internal var inferenceSessionId: String? = null
    internal var inferenceJob: Job? = null
    internal var imageModelInstallJob: Job? = null
    internal var localImageGenerationJob: Job? = null
    internal var neuralTtsDownloadJob: Job? = null
    internal var messageCollectionJob: Job? = null
    internal var currentAudioFile: File? = null
    
    internal val engineMutex = Mutex()

    internal var cachedSystemPrompt: String? = null
    internal var cachedTemperature: Double? = null
    internal var cachedTopK: Int? = null
    internal var cachedTopP: Double? = null
    internal var cachedMaxTokens: Int? = null
    internal val sessionMessageCounters = mutableMapOf<String, Int>()
    internal val sessionWarmTokens = mutableMapOf<String, Int>()

    internal val _pendingImageUri = MutableStateFlow<String?>(null)
    val pendingImageUri: StateFlow<String?> = _pendingImageUri.asStateFlow()

    internal val _pendingAudioUri = MutableStateFlow<String?>(null)
    val pendingAudioUri: StateFlow<String?> = _pendingAudioUri.asStateFlow()

    internal val _pendingTextDocument = MutableStateFlow<TextDocumentAttachment?>(null)
    val pendingTextDocument: StateFlow<TextDocumentAttachment?> = _pendingTextDocument.asStateFlow()

    internal val _textDocumentError = MutableStateFlow<String?>(null)
    val textDocumentError: StateFlow<String?> = _textDocumentError.asStateFlow()

    internal val _isCompressingContext = MutableStateFlow(false)
    val isCompressingContext: StateFlow<Boolean> = _isCompressingContext.asStateFlow()

    // Developer Inspection States
    private val _lastRawPrompt = MutableStateFlow("")
    val lastRawPrompt: StateFlow<String> = _lastRawPrompt.asStateFlow()

    private val _lastContextSummary = MutableStateFlow("")
    val lastContextSummary: StateFlow<String> = _lastContextSummary.asStateFlow()

    private val _localModelAssessment = MutableStateFlow<LocalModelAssessmentState>(LocalModelAssessmentState.Idle)
    val localModelAssessment: StateFlow<LocalModelAssessmentState> = _localModelAssessment.asStateFlow()

    fun runLocalModelAssessment() {
        if (_localModelAssessment.value == LocalModelAssessmentState.Running) return
        if (_modelStatus.value !is ModelStatus.Ready) {
            _localModelAssessment.value = LocalModelAssessmentState.Failed("Load a local model before running the assessment.")
            return
        }
        if (_isGenerating.value || _isSendingMessage.value) {
            _localModelAssessment.value = LocalModelAssessmentState.Failed("Wait for the current generation to finish before running the assessment.")
            return
        }
        viewModelScope.launch {
            _localModelAssessment.value = LocalModelAssessmentState.Running
            try {
                val results = gemmaInference.loadMutex.withDebugLock("loadMutex", "runLocalModelAssessment") {
                    engineMutex.withDebugLock("engineMutex", "runLocalModelAssessment") {
                        buildList {
                            for (check in LocalModelAssessment.checks) {
                                val generation = gemmaInference.sendAgenticMessage(
                                    fullPrompt = check.prompt,
                                    temperature = 0.0,
                                    topK = 1,
                                    topP = 1.0
                                ) ?: error("The active local model could not start a generation.")
                                val startedAt = android.os.SystemClock.elapsedRealtime()
                                var firstOutputAt: Long? = null
                                val answer = StringBuilder()
                                withTimeout(45_000L) {
                                    generation.collect { chunk ->
                                        if (chunk.isNotEmpty() && firstOutputAt == null) {
                                            firstOutputAt = android.os.SystemClock.elapsedRealtime()
                                        }
                                        answer.append(chunk)
                                        check(answer.length <= 2000) { "The model returned an unexpectedly long assessment response." }
                                    }
                                }
                                val responseTime = (firstOutputAt ?: android.os.SystemClock.elapsedRealtime()) - startedAt
                                add(LocalModelCheckResult(
                                    name = check.name,
                                    passed = LocalModelAssessment.matches(check.expected, answer.toString()),
                                    responseTimeMs = responseTime,
                                    output = answer.toString().trim().take(240)
                                ))
                            }
                        }
                    }
                }
                _localModelAssessment.value = LocalModelAssessmentState.Complete(results)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _localModelAssessment.value = LocalModelAssessmentState.Failed(
                    error.message ?: "The local model assessment did not complete."
                )
            }
        }
    }

    internal val _ttftMs = MutableStateFlow(0L)
    val ttftMs: StateFlow<Long> = _ttftMs.asStateFlow()

    internal val _generationSpeed = MutableStateFlow(0f)
    val generationSpeed: StateFlow<Float> = _generationSpeed.asStateFlow()

    // Hugging Face Integration
    private val hfClient = HuggingFaceClient()
    private val _hfModels = MutableStateFlow<List<HFModel>>(emptyList())
    private val _hfSearchQuery = MutableStateFlow("qwen gguf")
    val hfSearchQuery: StateFlow<String> = _hfSearchQuery.asStateFlow()
    private val _hfFormatFilter = MutableStateFlow(com.birkneo.Renai.ai.HFModelFormatFilter.ALL)
    val hfFormatFilter: StateFlow<com.birkneo.Renai.ai.HFModelFormatFilter> = _hfFormatFilter.asStateFlow()
    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    private val _downloadErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    private val modelDownloadUiState = combine(_downloadProgress, _downloadErrors) { progress, errors ->
        progress to errors
    }
    private val hfModelDownloadJobs = ConcurrentHashMap<String, Job>()
    private val _selectedVariants = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _isFetchingHF = MutableStateFlow(false)
    val isFetchingHF: StateFlow<Boolean> = _isFetchingHF.asStateFlow()

    private val _downloadedModels = MutableStateFlow<List<File>>(emptyList())
    val downloadedModels: StateFlow<List<File>> = _downloadedModels.asStateFlow()

    val hfAccessEnabled: StateFlow<Boolean> = settingsManager.hfAccessEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val workspaceEnabled: StateFlow<Boolean> = settingsManager.workspaceEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val webBrowsingEnabled: StateFlow<Boolean> = settingsManager.webBrowsingEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    internal val _miniBrowserUrl = MutableStateFlow<String?>(null)
    val miniBrowserUrl: StateFlow<String?> = _miniBrowserUrl.asStateFlow()

    internal val _isMiniBrowserOpen = MutableStateFlow(false)
    val isMiniBrowserOpen: StateFlow<Boolean> = _isMiniBrowserOpen.asStateFlow()

    val hfModelsUIState: StateFlow<List<HFModelUIState>> = combine(
        _hfModels, modelDownloadUiState, _hfFormatFilter, _selectedVariants, _downloadedModels
    ) { models, downloadState, formatFilter, selectedVariantMap, _ ->
        val (progressMap, errorMap) = downloadState
        val totalRam = getTotalRam()
        val modelsDir = File(getApplication<Application>().filesDir, "models")
        models.map { model ->
            val sanitizedId = model.id.replace("/", "_")
            val compatibleSiblings = HuggingFaceClient.extractCompatibleSiblings(model.siblings, formatFilter)
            val variants = compatibleSiblings.map { sibling ->
                val isGgufFile = sibling.rfilename.endsWith(".gguf", ignoreCase = true)
                val qTag = HuggingFaceClient.extractQuantizationTag(sibling.rfilename)
                    ?: HuggingFaceClient.extractQuantizationTag(model.id)
                val shards = if (isGgufFile) {
                    HuggingFaceClient.resolveAllShardsForFile(model.siblings, sibling.rfilename)
                } else {
                    listOf(sibling.rfilename)
                }
                val totalVariantBytes = if (shards.size > 1) {
                    model.siblings
                        ?.filter { it.rfilename in shards }
                        ?.sumOf { it.size ?: it.lfs?.size ?: 0L } ?: 0L
                } else {
                    sibling.size ?: sibling.lfs?.size ?: 0L
                }
                val localFile = if (isGgufFile) {
                    File(modelsDir, "${sanitizedId}__${sibling.rfilename.substringAfterLast('/')}")
                } else {
                    File(modelsDir, "$sanitizedId.litertlm")
                }
                val isRec = qTag?.equals("Q4_K_M", ignoreCase = true) == true
                val isLight = qTag != null && (
                    qTag.equals("Q4_0", ignoreCase = true) ||
                        qTag.equals("IQ4_XS", ignoreCase = true) ||
                        qTag.startsWith("Q3_", ignoreCase = true) ||
                        qTag.startsWith("IQ3_", ignoreCase = true)
                    )
                com.birkneo.Renai.ai.HFModelVariant(
                    rfilename = sibling.rfilename,
                    displayName = sibling.rfilename.substringAfterLast('/'),
                    quantTag = qTag,
                    sizeBytes = totalVariantBytes,
                    formattedSize = if (totalVariantBytes > 0) formatFileSize(totalVariantBytes) else null,
                    isGguf = isGgufFile,
                    isRecommended = isRec,
                    isLightweight = isLight,
                    isSplitPrimary = shards.size > 1,
                    shardCount = shards.size,
                    isDownloaded = localFile.exists(),
                    localPath = if (localFile.exists()) localFile.absolutePath else null
                )
            }

            val userSelectedFilename = selectedVariantMap[model.id]
            val defaultSibling = HuggingFaceClient.selectBestSibling(model.siblings, formatFilter)
            val activeVariant = variants.firstOrNull { it.rfilename == userSelectedFilename }
                ?: variants.firstOrNull { it.rfilename == defaultSibling?.rfilename }
                ?: variants.firstOrNull()

            val targetSibling = model.siblings?.firstOrNull { it.rfilename == activeVariant?.rfilename }
                ?: defaultSibling

            val isGguf = activeVariant?.isGguf == true ||
                targetSibling?.rfilename?.endsWith(".gguf", ignoreCase = true) == true ||
                model.tags?.any { it.equals("gguf", ignoreCase = true) } == true ||
                model.id.contains("gguf", ignoreCase = true)

            val ext = if (isGguf) "gguf" else "litertlm"
            val primaryLocalFile = if (isGguf && targetSibling != null) {
                File(modelsDir, "${sanitizedId}__${targetSibling.rfilename.substringAfterLast('/')}")
            } else {
                File(modelsDir, "$sanitizedId.$ext")
            }
            val legacyLocalFile = File(modelsDir, "$sanitizedId.litertlm")
            val resolvedLocalFile = when {
                primaryLocalFile.exists() -> primaryLocalFile
                legacyLocalFile.exists() -> legacyLocalFile
                else -> primaryLocalFile
            }

            // Priority: activeVariant.sizeBytes -> sibling.size -> sibling.lfs.size -> localFile.length() -> 0L
            val fileSize = activeVariant?.sizeBytes?.takeIf { it > 0L }
                ?: targetSibling?.size
                ?: targetSibling?.lfs?.size
                ?: (if (resolvedLocalFile.exists()) resolvedLocalFile.length() else 0L)

            // Extract quantization from sibling filename, tags, or repository ID
            val qTags = mutableListOf<String>()
            val quantMatch = activeVariant?.quantTag
                ?: targetSibling?.rfilename?.let { HuggingFaceClient.extractQuantizationTag(it) }
                ?: HuggingFaceClient.extractQuantizationTag(model.id)

            if (quantMatch != null) {
                qTags.add(quantMatch)
            } else {
                val searchPool = (model.tags ?: emptyList()) + model.id
                val is4bit = searchPool.any { it.contains("int4", true) || it.contains("4bit", true) || it.contains("q4", true) }
                val is8bit = searchPool.any { it.contains("int8", true) || it.contains("8bit", true) || it.contains("q8", true) }
                val isFp16 = searchPool.any { it.contains("fp16", true) || it.contains("f16", true) }
                if (is4bit) qTags.add("INT4")
                if (is8bit) qTags.add("INT8")
                if (isFp16) qTags.add("FP16")
            }

            val isRecommended = quantMatch?.equals("Q4_K_M", ignoreCase = true) == true
            val isLightweight = quantMatch != null && (
                quantMatch.equals("Q4_0", ignoreCase = true) ||
                    quantMatch.equals("IQ4_XS", ignoreCase = true) ||
                    quantMatch.startsWith("Q3_", ignoreCase = true) ||
                    quantMatch.startsWith("IQ3_", ignoreCase = true)
                )

            // RAM Guard: Estimated runtime footprint (model file + ~512MB KV/runtime overhead) vs 75% of total RAM
            val estimatedRuntimeBytes = fileSize + (512L * 1024L * 1024L)
            val hasWarning = when {
                fileSize > 0 && totalRam > 0 && estimatedRuntimeBytes > (totalRam * 0.75) -> true
                fileSize > (totalRam * 0.35) && totalRam > 0 -> true
                model.id.contains("7b", true) && totalRam < 8L * 1024 * 1024 * 1024 -> true
                model.id.contains("4b", true) && totalRam < 6L * 1024 * 1024 * 1024 -> true
                else -> false
            }

            HFModelUIState(
                model = model,
                isDownloaded = resolvedLocalFile.exists(),
                localPath = if (resolvedLocalFile.exists()) resolvedLocalFile.absolutePath else null,
                downloadProgress = progressMap[model.id],
                isDownloading = progressMap.containsKey(model.id),
                downloadError = errorMap[model.id],
                formattedSize = if (fileSize > 0) formatFileSize(fileSize) else null,
                hasRamWarning = hasWarning,
                quantizationTags = qTags,
                isGguf = isGguf,
                primaryQuantization = quantMatch,
                isRecommendedQuant = isRecommended,
                isLightweightQuant = isLightweight,
                selectedVariant = activeVariant,
                availableVariants = variants,
                formattedDownloads = HuggingFaceClient.formatMetricCount(model.downloads),
                formattedLikes = HuggingFaceClient.formatMetricCount(model.likes)
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun formatFileSize(size: Long): String {
        if (size <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
        return String.format("%.1f %s", size / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
    }

    fun getTotalDeviceRamGb(): Float {
        return getTotalRam().toFloat() / (1024f * 1024f * 1024f)
    }

    private fun getTotalRam(): Long {
        val activityManager = getApplication<Application>().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.totalMem
    }

    private fun needsHuggingFaceTreeMetadata(siblings: List<com.birkneo.Renai.ai.HFSibling>?): Boolean {
        val compatible = HuggingFaceClient.extractCompatibleSiblings(siblings)
        return compatible.isEmpty() || compatible.any { sibling ->
            val size = sibling.size ?: sibling.lfs?.size ?: 0L
            size <= 0L || (size >= 1024L * 1024L && sibling.lfs?.checksumSha256 == null)
        }
    }

    fun selectHFModelVariant(modelId: String, rfilename: String) {
        _selectedVariants.update { it + (modelId to rfilename) }
    }

    fun enrichModelTreeSizes(modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentModel = _hfModels.value.firstOrNull { it.id == modelId } ?: return@launch
            if (!needsHuggingFaceTreeMetadata(currentModel.siblings)) return@launch
            val treeSiblings = hfClient.fetchModelTree(modelId)
            if (treeSiblings.isNotEmpty()) {
                _hfModels.update { list ->
                    list.map { item ->
                        if (item.id == modelId) item.copy(siblings = treeSiblings) else item
                    }
                }
            }
        }
    }

    fun setHFFormatFilter(filter: com.birkneo.Renai.ai.HFModelFormatFilter) {
        _hfFormatFilter.value = filter
        if (hfAccessEnabled.value) {
            fetchHuggingFaceModels()
        }
    }

    fun fetchHuggingFaceModels(query: String? = null) {
        if (_isFetchingHF.value || !hfAccessEnabled.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isFetchingHF.value = true
            if (query != null) {
                _hfSearchQuery.value = query
            }
            val searchQuery = query ?: _hfSearchQuery.value
            val models = hfClient.fetchModels(searchQuery, _hfFormatFilter.value)
            _hfModels.value = models
            _isFetchingHF.value = false

            // Asynchronously enrich the top 8 results with file sizes and LFS checksums if missing
            models.take(8).forEach { model ->
                if (needsHuggingFaceTreeMetadata(model.siblings)) {
                    launch(Dispatchers.IO) {
                        val tree = hfClient.fetchModelTree(model.id)
                        if (tree.isNotEmpty()) {
                            _hfModels.update { currentList ->
                                currentList.map { m ->
                                    if (m.id == model.id) m.copy(siblings = tree) else m
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun setHfAccessEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setHfAccessEnabled(enabled)
            if (enabled) {
                fetchHuggingFaceModels()
            } else {
                _hfModels.value = emptyList()
            }
        }
    }

    fun onHFSearchQueryChanged(query: String) {
        _hfSearchQuery.value = query
    }

    fun refreshDownloadedModels() {
        viewModelScope.launch {
            refreshDownloadedModelsInternal()
        }
    }

    private suspend fun refreshDownloadedModelsInternal() {
        withContext(Dispatchers.IO) {
            val modelsDir = File(getApplication<Application>().filesDir, "models")
            if (modelsDir.exists()) {
                val files = modelsDir.listFiles { file ->
                    file.isFile && (
                        file.name.endsWith(".litertlm", ignoreCase = true) ||
                            file.name.endsWith(".gguf", ignoreCase = true) ||
                            file.name.endsWith(".bin", ignoreCase = true) ||
                            file.name.endsWith(".tflite", ignoreCase = true)
                        )
                }?.sortedByDescending { it.lastModified() } ?: emptyList()
                _downloadedModels.value = files
            } else {
                _downloadedModels.value = emptyList()
            }
        }
    }

    fun downloadHFModel(model: HFModel, explicitFileName: String? = null) {
        if (hfModelDownloadJobs[model.id]?.isActive == true) return
        _downloadErrors.update { it - model.id }
        val selectedFile = explicitFileName ?: _selectedVariants.value[model.id]
        val targetSibling = model.siblings?.firstOrNull { it.rfilename == selectedFile }
            ?: HuggingFaceClient.selectBestSibling(model.siblings, _hfFormatFilter.value)
            ?: return
        val fileName = targetSibling.rfilename
        val isGguf = fileName.endsWith(".gguf", ignoreCase = true)
        val modelsDir = File(getApplication<Application>().filesDir, "models")
        val sanitizedId = model.id.replace("/", "_")

        val downloadJob = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val shardsToDownload = if (isGguf) {
                HuggingFaceClient.resolveAllShardsForFile(model.siblings, fileName)
            } else {
                listOf(fileName)
            }

            try {
                var allSucceeded = true
                for ((index, shardPath) in shardsToDownload.withIndex()) {
                    val destFile = if (isGguf) {
                        File(modelsDir, "${sanitizedId}__${shardPath.substringAfterLast('/')}")
                    } else {
                        File(modelsDir, "$sanitizedId.litertlm")
                    }
                    val expectedSha256 = model.siblings
                        ?.firstOrNull { it.rfilename == shardPath }
                        ?.lfs
                        ?.checksumSha256
                    val success = hfClient.downloadModel(
                        modelId = model.id,
                        fileName = shardPath,
                        destFile = destFile,
                        expectedSha256 = expectedSha256
                    ) { shardProgress ->
                        val overall = (index.toFloat() + shardProgress) / shardsToDownload.size.toFloat()
                        _downloadProgress.update { it + (model.id to overall) }
                    }
                    if (!success) {
                        allSucceeded = false
                        break
                    }
                }

                if (allSucceeded) {
                    _downloadErrors.update { it - model.id }
                    refreshDownloadedModels()
                } else {
                    _downloadErrors.update {
                        it + (model.id to "Download failed or the file did not pass verification. Check your connection and retry.")
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _downloadErrors.update { it + (model.id to "Download cancelled. You can retry it.") }
                throw cancelled
            } catch (error: Exception) {
                _downloadErrors.update { it + (model.id to "Download failed. Check your connection and retry.") }
                android.util.Log.e("ChatViewModel", "Unable to download model ${model.id}", error)
            } finally {
                val ownJob = currentCoroutineContext()[Job]
                if (hfModelDownloadJobs.remove(model.id, ownJob)) {
                    _downloadProgress.update { it - model.id }
                }
            }
        }

        synchronized(hfModelDownloadJobs) {
            if (hfModelDownloadJobs[model.id]?.isActive == true) {
                downloadJob.cancel()
                return
            }
            hfModelDownloadJobs[model.id] = downloadJob
            _downloadProgress.update { it + (model.id to 0f) }
            downloadJob.start()
        }
    }

    fun cancelHFModelDownload(modelId: String) {
        synchronized(hfModelDownloadJobs) {
            hfModelDownloadJobs[modelId]?.cancel(
                kotlinx.coroutines.CancellationException("Download cancelled by user")
            )
        }
    }

    fun deleteHFModel(modelId: String) {
        if (modelId.isBlank()) return
        val sanitizedId = modelId.replace("/", "_")
        val requestGeneration = modelOperationGeneration.get()
        deleteModelFiles(requestGeneration) { modelsDir ->
            modelsDir.listFiles()?.filter {
                ModelFileStoragePolicy.belongsToHuggingFaceRepository(it.name, sanitizedId)
            }.orEmpty()
        }
    }

    fun deleteLocalModelFile(file: File) {
        val requestGeneration = modelOperationGeneration.get()
        deleteModelFiles(requestGeneration) { listOf(file) }
    }

    private fun deleteModelFiles(
        requestGeneration: Long,
        resolveCandidates: (File) -> List<File>
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var deletionStarted = false
                modelOperationMutex.withLock {
                    if (modelOperationGeneration.get() != requestGeneration) return@withLock

                    val modelsDir = File(getApplication<Application>().filesDir, "models").canonicalFile
                    val targets = ModelFileStoragePolicy.containedModelFiles(
                        modelsDirectory = modelsDir,
                        candidates = resolveCandidates(modelsDir)
                    )
                    if (targets.isEmpty()) return@withLock

                    val activePath = gemmaInference.getLoadedModelPath()
                        ?.let { path -> runCatching { File(path).canonicalFile }.getOrNull() }
                    if (activePath != null && activePath in targets) {
                        stopGeneration()
                        stopSpeaking()
                        gemmaInference.close()
                        inferenceSessionId = null
                        _modelStatus.value = ModelStatus.NotLoaded
                        ModelPersistenceService.stop(getApplication())

                        if (modelOperationGeneration.get() != requestGeneration) return@withLock
                        val configuredPath = settingsManager.modelPath.first()
                            ?.let { path -> runCatching { File(path).canonicalFile }.getOrNull() }
                        if (configuredPath == activePath) settingsManager.setModelPath("")
                    }

                    if (modelOperationGeneration.get() != requestGeneration) return@withLock
                    deletionStarted = true
                    targets.forEach { target ->
                        if (!target.delete() && target.exists()) {
                            android.util.Log.w("ChatViewModel", "Could not delete a downloaded model file")
                        }
                    }
                }
                if (deletionStarted) refreshDownloadedModels()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.e("ChatViewModel", "Unable to delete downloaded model files", error)
            }
        }
    }

    fun updateInspectionData(prompt: String, summary: String) {
        viewModelScope.launch {
            if (settingsManager.livePromptLogging.first()) {
                _lastRawPrompt.value = prompt
                _lastContextSummary.value = summary
            } else {
                _lastRawPrompt.value = ""
                _lastContextSummary.value = ""
            }
        }
    }

    fun updateVitals(ttft: Long, speed: Float) {
        _ttftMs.value = ttft
        _generationSpeed.value = speed
    }

    init {
        viewModelScope.launch {
            runStartupSequence()
            observeHardwareSettingsForReload()
        }
    }

    private suspend fun runStartupSequence() {
        val appContext = getApplication<Application>()

        // Phase 1: Initialize underlying storage, cleanup, preferences, DB, and visual assets off main thread.
        _startupState.value = AppStartupState(
            phase = AppStartupPhase.INITIALIZING_SYSTEM,
            progress = AppStartupPolicy.SYSTEM_INIT_BASE_PROGRESS
        )

        var lockEnabled = false
        var initialModelPath: String? = null
        withContext(Dispatchers.IO) {
            gemmaInference.cleanupMediaCache()
            refreshDownloadedModelsInternal()
            repository.deleteIncognitoSessions()
            try {
                val referencedMedia = repository.getReferencedMediaPaths()
                MediaPersistenceManager.cleanupOrphanedMedia(
                    appContext,
                    referencedMedia
                )
                AssistantScreenshotStorage.cleanupUnreferencedLegacyScreenshots(
                    File(appContext.filesDir, "media"),
                    referencedMedia
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                android.util.Log.w("ChatViewModel", "Unable to clean orphaned media", error)
            }

            // Hydrate DataStore & Room caches before UI renders its first interactive screens.
            lockEnabled = settingsManager.appLockEnabled.first()
            settingsManager.onboardingCompleted.first()
            settingsManager.personalizationConfig.first()
            settingsManager.bottomSearchBar.first()
            settingsManager.workspaceEnabled.first()
            initialModelPath = resolveBootModelPath()
            runCatching { repository.getAllSessionsFlow().first() }
        }

        val hasModelToPreload = AppStartupPolicy.shouldAutoLoadModelAtBoot(
            lockEnabled = lockEnabled,
            isUnlocked = _isUnlocked.value,
            isTransientUnlock = _isTransientUnlock.value,
            resolvedModelPath = initialModelPath,
            alreadyLoadedPath = gemmaInference.getLoadedModelPath()
        )

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.INITIALIZING_SYSTEM,
            progress = AppStartupPolicy.SYSTEM_INIT_ASSETS_PROGRESS,
            statusDetail = "Loading mascot sprites and retrieval engine…",
            hasModelToPreload = hasModelToPreload
        )

        withContext(Dispatchers.IO) {
            runCatching { DreadmireSpriteSheetCache.getOrLoad(appContext) }
            runCatching { embeddingInference.ensureLoaded() }
        }

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.INITIALIZING_SYSTEM,
            progress = AppStartupPolicy.SYSTEM_INIT_DONE_PROGRESS,
            statusDetail = "Core services ready.",
            hasModelToPreload = hasModelToPreload
        )

        // Phase 2: Mount and settle the underlying Compose UI BEFORE heavy model allocation starts.
        val startLocked = lockEnabled && !_isUnlocked.value && !_isTransientUnlock.value
        val initialUiTarget = if (startLocked) StartupUiTarget.LOCK_SCREEN else StartupUiTarget.MAIN_APP

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.WARMING_UI,
            progress = AppStartupPolicy.UI_WARMUP_START_PROGRESS,
            hasModelToPreload = hasModelToPreload
        )

        withTimeoutOrNull(AppStartupPolicy.UI_RENDER_WAIT_TIMEOUT_MS) {
            uiTargetRenderTicks.first { (it[initialUiTarget] ?: 0L) > 0L }
        }

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.WARMING_UI,
            progress = AppStartupPolicy.UI_WARMUP_SETTLING_PROGRESS,
            statusDetail = "Stabilizing interface frames before model load…",
            hasModelToPreload = hasModelToPreload
        )
        delay(AppStartupPolicy.UI_SETTLE_WINDOW_MS)

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.WARMING_UI,
            progress = AppStartupPolicy.UI_WARMUP_DONE_PROGRESS,
            statusDetail = "Interface ready.",
            hasModelToPreload = hasModelToPreload
        )

        if (startLocked) {
            // Reveal the settled LockScreen; model remains unloaded until user unlocks.
            val preUnlockMainTick = uiTargetRenderTicks.value[StartupUiTarget.MAIN_APP] ?: 0L
            _startupState.value = AppStartupState(
                phase = AppStartupPhase.READY,
                progress = 1f,
                hasModelToPreload = false
            )

            combine(_isUnlocked, _isTransientUnlock) { unlocked, transient ->
                unlocked || transient
            }.first { it }

            // Let MainApp finish its unlock morph & initial frame layout before loading the model.
            withTimeoutOrNull(AppStartupPolicy.UI_RENDER_WAIT_TIMEOUT_MS) {
                uiTargetRenderTicks.first { (it[StartupUiTarget.MAIN_APP] ?: 0L) > preUnlockMainTick }
            }
            delay(AppStartupPolicy.POST_UNLOCK_UI_SETTLE_WINDOW_MS)

            val unlockedPath = resolveBootModelPath()
            val loadedPath = gemmaInference.getLoadedModelPath()
            if (AppStartupPolicy.isModelAlreadyLoaded(unlockedPath, loadedPath)) {
                _modelStatus.value = ModelStatus.Ready
            } else if (AppStartupPolicy.shouldAutoLoadModelAtBoot(
                    lockEnabled = lockEnabled,
                    isUnlocked = _isUnlocked.value,
                    isTransientUnlock = _isTransientUnlock.value,
                    resolvedModelPath = unlockedPath,
                    alreadyLoadedPath = loadedPath
                )
            ) {
                loadModel(unlockedPath!!)
            }
            return
        }

        // Phase 3: Load configured model now that the underlying system and UI are settled.
        val resolvedPath = resolveBootModelPath() ?: initialModelPath
        val alreadyLoadedPath = gemmaInference.getLoadedModelPath()
        if (AppStartupPolicy.isModelAlreadyLoaded(resolvedPath, alreadyLoadedPath)) {
            _modelStatus.value = ModelStatus.Ready
        } else if (AppStartupPolicy.shouldAutoLoadModelAtBoot(
                lockEnabled = lockEnabled,
                isUnlocked = _isUnlocked.value,
                isTransientUnlock = _isTransientUnlock.value,
                resolvedModelPath = resolvedPath,
                alreadyLoadedPath = alreadyLoadedPath
            )
        ) {
            _startupState.value = AppStartupState(
                phase = AppStartupPhase.LOADING_MODEL,
                progress = AppStartupPolicy.MODEL_LOAD_START_PROGRESS,
                statusDetail = AppStartupPolicy.modelLoadDetail(0f),
                modelProgress = 0f,
                hasModelToPreload = true
            )
            val operation = modelOperationGeneration.incrementAndGet()
            modelOperationMutex.withLock {
                loadModelLocked(
                    path = resolvedPath!!,
                    operation = operation,
                    reportStartupProgress = true
                )
            }
        }

        // Phase 4: Brief post-load stabilization beat so RenderThread/GC settle before reveal.
        val beforeSettleTick = postModelFramesSettledSignal.value
        _startupState.value = AppStartupState(
            phase = AppStartupPhase.STABILIZING,
            progress = AppStartupPolicy.STABILIZING_PROGRESS,
            hasModelToPreload = hasModelToPreload
        )
        withTimeoutOrNull(AppStartupPolicy.POST_MODEL_FRAME_WAIT_TIMEOUT_MS) {
            postModelFramesSettledSignal.first { it > beforeSettleTick }
        }
        delay(AppStartupPolicy.POST_MODEL_SETTLE_WINDOW_MS)

        _startupState.value = AppStartupState(
            phase = AppStartupPhase.READY,
            progress = 1f,
            hasModelToPreload = hasModelToPreload
        )
    }

    private suspend fun resolveBootModelPath(): String? {
        val persisted = settingsManager.modelPath.first()
        if (!persisted.isNullOrEmpty()) return persisted
        val internalModelFile = File(getApplication<Application>().filesDir, "model.litertlm")
        return if (internalModelFile.exists()) internalModelFile.absolutePath else null
    }

    private suspend fun observeHardwareSettingsForReload() {
        // AUTO-RELOAD on hardware settings change
        combine(
            settingsManager.computeAccelerator,
            settingsManager.ggufAccelerator,
            settingsManager.cpuThreadCount,
            settingsManager.ggufContextLength
        ) { acc, ggufAcc, threads, ctxLen ->
            "$acc|$ggufAcc|$threads|$ctxLen"
        }
            .drop(1) // Skip initial value
            .distinctUntilChanged()
            .collect {
                val currentPath = settingsManager.modelPath.first()
                if (!currentPath.isNullOrEmpty()) {
                    loadModel(currentPath)
                }
            }
    }

    fun loadModel(path: String) {
        val operation = modelOperationGeneration.incrementAndGet()
        viewModelScope.launch {
            modelOperationMutex.withLock { loadModelLocked(path, operation) }
        }
    }

    private suspend fun loadModelLocked(
        path: String,
        operation: Long,
        reportStartupProgress: Boolean = false
    ) {
        if (modelOperationGeneration.get() != operation) return
        _modelStatus.value = ModelStatus.Loading(0f)
        val temperature = settingsManager.temperature.first()
        val maxTokens = settingsManager.maxTokens.first()
        val topK = settingsManager.topK.first()
        val topP = settingsManager.topP.first()
        val minP = settingsManager.minP.first()
        val repeatPenalty = settingsManager.repeatPenalty.first()
        val contextLength = settingsManager.ggufContextLength.first()
        val cpuThreads = settingsManager.cpuThreadCount.first()

        val detectedEngine = com.birkneo.Renai.ai.engine.EngineType.detectFromPath(path)
        val accelerator = if (detectedEngine == com.birkneo.Renai.ai.engine.EngineType.GGUF) {
            settingsManager.ggufAccelerator.first()
        } else {
            settingsManager.computeAccelerator.first()
        }

        val status = gemmaInference.loadModel(
            modelPathOrUri = path,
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
            if (modelOperationGeneration.get() == operation) {
                _modelStatus.value = ModelStatus.Loading(progress)
                if (reportStartupProgress) {
                    _startupState.update { current ->
                        if (current.phase == AppStartupPhase.LOADING_MODEL) {
                            current.copy(
                                progress = AppStartupPolicy.mapModelProgressToBootProgress(progress),
                                modelProgress = progress,
                                statusDetail = AppStartupPolicy.modelLoadDetail(progress)
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        }
        if (modelOperationGeneration.get() != operation) return
        _modelStatus.value = status
        if (status is ModelStatus.Ready) {
            ModelPersistenceService.start(getApplication())
            if (modelOperationGeneration.get() != operation) {
                ModelPersistenceService.stop(getApplication())
                return
            }
            inferenceSessionId = null
            settingsManager.setInferenceEngineType(detectedEngine.name)
            if (modelOperationGeneration.get() == operation) {
                gemmaInference.getLoadedModelPath()?.let { loadedPath ->
                    settingsManager.setModelPath(loadedPath)
                }
            }
        } else if (status is ModelStatus.Error) {
            settingsManager.setModelPath("")
        }
    }

    internal suspend fun <T> withChatModelTemporarilyUnloaded(block: suspend () -> T): T =
        modelOperationMutex.withLock {
            val modelPathToRestore = if (_modelStatus.value is ModelStatus.Ready) {
                gemmaInference.getLoadedModelPath()
            } else null
            val operation = modelOperationGeneration.incrementAndGet()
            if (modelPathToRestore != null) {
                gemmaInference.close()
                inferenceSessionId = null
                _modelStatus.value = ModelStatus.NotLoaded
                ModelPersistenceService.stop(getApplication())
            }

            try {
                block()
            } finally {
                if (modelPathToRestore != null &&
                    File(modelPathToRestore).exists() &&
                    modelOperationGeneration.get() == operation
                ) {
                    loadModelLocked(modelPathToRestore, operation)
                }
            }
        }

    fun unloadModel() {
        val operation = modelOperationGeneration.incrementAndGet()
        stopGeneration()
        stopSpeaking()
        viewModelScope.launch {
            modelOperationMutex.withLock {
                if (modelOperationGeneration.get() != operation) return@withLock
                gemmaInference.close()
                if (modelOperationGeneration.get() == operation) {
                    _modelStatus.value = ModelStatus.NotLoaded
                    settingsManager.setModelPath("")
                }
            }
        }
        ModelPersistenceService.stop(getApplication())
    }

    fun stopGeneration() {
        inferenceJob?.cancel()
        _isGenerating.value = false
        _streamingMessage.value = null
    }

    fun speak(text: String, messageId: String? = null) {
        if (_speakingMessageId.value != null && _speakingMessageId.value == messageId && isSpeaking.value) {
            stopSpeaking()
        } else {
            _speakingMessageId.value = messageId
            ttsManager.speak(text)
        }
    }

    fun stopSpeaking() {
        _speakingMessageId.value = null
        ttsManager.stop()
    }

    fun downloadNeuralTtsModel(
        tier: com.birkneo.Renai.ai.tts.TtsEngineTier,
        primaryVoice: com.birkneo.Renai.ai.tts.KokoroVoice
    ) {
        if (neuralTtsDownloadJob?.isActive == true) return
        neuralTtsDownloadJob = viewModelScope.launch {
            ttsManager.downloadNeuralModel(tier, primaryVoice)
        }
    }

    fun cancelNeuralTtsModelDownload() {
        ttsManager.modelManager.cancelDownload()
    }

    fun deleteNeuralTtsModel(tier: com.birkneo.Renai.ai.tts.TtsEngineTier) {
        viewModelScope.launch {
            ttsManager.deleteNeuralModel(tier)
        }
    }

    fun refreshNeuralTtsStatus(tier: com.birkneo.Renai.ai.tts.TtsEngineTier) {
        ttsManager.modelManager.refreshStatus(tier)
        ttsManager.updateEngineLabel(tier)
    }

    fun previewTtsVoice(sampleText: String = "Hello! I am Renai, speaking with on-device neural synthesis.") {
        _speakingMessageId.value = "tts_preview"
        ttsManager.speak(sampleText)
    }

    fun setUnlocked(unlocked: Boolean) {
        _isUnlocked.value = unlocked
        if (unlocked) _isTransientUnlock.value = false
    }

    fun setTransientUnlock(unlocked: Boolean) {
        _isTransientUnlock.value = unlocked
    }

    fun triggerIncognitoChat() {
        _pendingIncognitoChat.value = true
        _isTransientUnlock.value = true
    }

    fun consumeIncognitoChat() {
        _pendingIncognitoChat.value = false
    }

    fun nukeDatabase() {
        viewModelScope.launch(Dispatchers.IO) {
            com.birkneo.Renai.data.database.ChatDatabase.getDatabase(getApplication()).clearAllTables()
            repository.nukeVolatileMessages()
            MediaPersistenceManager.cleanupOrphanedMedia(getApplication(), emptySet())
            _currentSessionIdFlow.value = null
        }
    }

    fun setVerboseLogging(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setVerboseLogging(enabled)
        }
    }

    fun setLivePromptLogging(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLivePromptLogging(enabled)
            if (!enabled) {
                _lastRawPrompt.value = ""
                _lastContextSummary.value = ""
            }
        }
    }

    fun setWorkspaceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setWorkspaceEnabled(enabled)
        }
    }

    fun openMiniBrowser(url: String) {
        _miniBrowserUrl.value = url
        _isMiniBrowserOpen.value = true
    }

    fun closeMiniBrowser() {
        _isMiniBrowserOpen.value = false
    }

    /** Copies an incoming share into this fresh chat's durable attachment flow. */
    fun prepareExternalShare(sessionId: String, content: ExternalShareContent) {
        val generation = externalShareGeneration.incrementAndGet()
        viewModelScope.launch {
            var imagePath = content.imageUri
            var audioPath = content.audioUri
            var document = content.document
            val errors = mutableListOf<String>()
            if (imagePath != null) {
                val sharedImageUri = imagePath
                try {
                    imagePath = withContext(Dispatchers.IO) {
                        MediaPersistenceManager.persistMedia(getApplication(), sharedImageUri)
                    }
                    if (imagePath == null) errors += "Could not save the shared image. Select it again and retry."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    imagePath = null
                    errors += error.message ?: "Could not save the shared image. Select it again and retry."
                }
            }
            if (audioPath != null) {
                val sharedAudioUri = audioPath
                try {
                    audioPath = withContext(Dispatchers.IO) {
                        MediaPersistenceManager.persistMedia(getApplication(), sharedAudioUri)
                    }
                    if (audioPath == null) errors += "Could not save the shared audio. Share it again and retry."
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    audioPath = null
                    errors += error.message ?: "Could not save the shared audio. Share it again and retry."
                }
            }
            content.documentUri?.let { sharedDocumentUri ->
                try {
                    document = withContext(Dispatchers.IO) {
                        LocalTextDocumentReader.read(getApplication(), Uri.parse(sharedDocumentUri))
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    document = null
                    errors += error.message ?: "Could not read the shared document. Select it again and retry."
                }
            }

            if (generation != externalShareGeneration.get()) {
                withContext(Dispatchers.IO) {
                    imagePath?.let { MediaPersistenceManager.deleteMedia(getApplication(), it) }
                    audioPath?.let { MediaPersistenceManager.deleteMedia(getApplication(), it) }
                }
                return@launch
            }
            _pendingExternalShare.value = PendingExternalShare(
                targetSessionId = sessionId,
                content = content.copy(
                    imageUri = imagePath,
                    audioUri = audioPath,
                    documentUri = null,
                    document = document
                ),
                errorMessage = errors.takeIf { it.isNotEmpty() }?.joinToString(" ")
            )
        }
    }

    fun consumePendingExternalShare(sessionId: String): PendingExternalShare? {
        val pending = _pendingExternalShare.value?.takeIf { it.targetSessionId == sessionId } ?: return null
        _pendingExternalShare.value = null
        return pending
    }

    fun showExternalShareError(message: String?) {
        _messageSendError.value = message
    }

    fun setWebBrowsingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setWebBrowsingEnabled(enabled)
            cachedSystemPrompt = null
        }
    }

    fun updateInferenceConfig() {
        viewModelScope.launch {
            val temperature = settingsManager.temperature.first()
            val maxTokens = settingsManager.maxTokens.first()
            val topK = settingsManager.topK.first()
            val topP = settingsManager.topP.first()

            modelOperationMutex.withLock {
                if (_modelStatus.value !is ModelStatus.Ready) return@withLock
                gemmaInference.loadMutex.withLock {
                    engineMutex.withLock {
                        if (_modelStatus.value !is ModelStatus.Ready) return@withLock
                        gemmaInference.resetConversation(
                            temperature = temperature,
                            maxTokens = maxTokens,
                            topK = topK,
                            topP = topP
                        )
                    }
                }
            }
        }
    }

    suspend fun getAppLockRetryRemainingMillis(): Long {
        val state = settingsManager.getAppLockThrottleState()
        return AppLockThrottlePolicy.remainingMillis(state, System.currentTimeMillis())
    }

    suspend fun verifyAndUnlock(password: String): AppLockUnlockResult {
        val now = System.currentTimeMillis()
        val currentState = settingsManager.getAppLockThrottleState()
        val currentLockout = AppLockThrottlePolicy.remainingMillis(currentState, now)
        if (currentLockout > 0L) return AppLockUnlockResult.RateLimited(currentLockout)

        if (settingsManager.verifyAppLockPassword(password)) {
            settingsManager.resetAppLockThrottle()
            _isUnlocked.value = true
            return AppLockUnlockResult.Unlocked
        }

        val failedState = settingsManager.recordAppLockFailure(now)
        val retryDelay = AppLockThrottlePolicy.remainingMillis(failedState, System.currentTimeMillis())
        return if (retryDelay > 0L) AppLockUnlockResult.RateLimited(retryDelay)
        else AppLockUnlockResult.Incorrect
    }

    fun estimateTokens(text: String): Int = gemmaInference.estimateTokens(text)

    override fun onCleared() {
        val unfinishedRecording = currentAudioFile
        currentAudioFile = null
        GemmaContainer.cleanupChatViewModelResources(getApplication(), unfinishedRecording)
    }
}

data class PendingMessageNavigation(val sessionId: String, val messageId: String)

data class PendingExternalShare(
    val targetSessionId: String,
    val content: ExternalShareContent,
    val errorMessage: String? = null
)
