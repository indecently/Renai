package com.birkneo.Renai.ai

/**
 * MODIFICATION NOTICE:
 * This file has been modified from its original state to support the Renai project's 
 * specific requirements for local inference, multi-threading, and hardware acceleration.
 * Gemma is provided under and subject to the Gemma Terms of Use.
 */

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process

import com.birkneo.Renai.ai.engine.EngineType
import com.birkneo.Renai.ai.engine.GgufInference
import com.birkneo.Renai.ai.engine.GgufToLiteRtLmTranspiler
import com.birkneo.Renai.ai.engine.HardwareBackend
import com.birkneo.Renai.ai.engine.ModelLoadConfig
import com.birkneo.Renai.ai.engine.SamplingParams
import com.birkneo.Renai.ai.engine.StatelessGenerationRequest
import com.birkneo.Renai.ai.engine.UserTurnInput
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.zip.ZipFile

sealed class ModelStatus {
    object NotLoaded : ModelStatus()
    data class Loading(val progress: Float = 0f) : ModelStatus()
    object Ready : ModelStatus()
    data class Error(val message: String) : ModelStatus()
}

class GemmaInference(private val context: Context) {
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var currentModelPath: String? = null
    private var hasAudioExecutor: Boolean = false
    var currentMaxTokens: Int = 2048
    private var currentAccelerator: String = "GPU"
    private var activeEngineType: EngineType = EngineType.LITERT
    val loadMutex = Mutex()

    @Volatile
    var lastInspectedGgufMetadata: GgufToLiteRtLmTranspiler.GgufHeaderMetadata? = null
        private set

    @Volatile
    var lastTranspilationResult: GgufToLiteRtLmTranspiler.TranspilationResult? = null
        private set

    internal val ggufTranspiler: GgufToLiteRtLmTranspiler by lazy {
        GgufToLiteRtLmTranspiler(
            cacheRootDir = File(context.cacheDir, "gguf2litertlm_bundles")
        )
    }

    private val powerManager by lazy { context.getSystemService(Context.POWER_SERVICE) as PowerManager }

    fun isNpuSupported(): Boolean {
        // Check if NPU dispatch libraries actually exist to avoid native crashes.
        // When extractNativeLibs="false" (required for 16KB alignment), we must check the APK.
        return try {
            val apkFile = File(context.applicationInfo.sourceDir)
            ZipFile(apkFile).use { zip ->
                zip.entries().asSequence().any {
                    it.name.contains("liblitert_dispatch.so") || it.name.contains("libQnn.so")
                }
            }
        } catch (e: Exception) {
            // Fallback to filesystem check for older configurations or during development
            val nativeLibDir = context.applicationInfo.nativeLibraryDir
            val libFolder = File(nativeLibDir)
            libFolder.exists() && libFolder.listFiles()?.any {
                it.name.contains("liblitert_dispatch") || it.name.contains("libQnn")
            } == true
        }
    }

    // ARCHITECTURAL OPTIMIZATION: Separate dispatchers for User Inference and Background Tasks
    // Prevents Auto-Summarization from starving active chat responsiveness.
    private var userInferenceExecutor = createExecutorService("gemma-user-inference", Thread.MAX_PRIORITY)
    private var backgroundTaskExecutor = createExecutorService("gemma-background-task", Thread.NORM_PRIORITY)
    
    private var userInferenceDispatcher: CoroutineDispatcher = userInferenceExecutor.asCoroutineDispatcher()
    internal var backgroundTaskDispatcher: CoroutineDispatcher = backgroundTaskExecutor.asCoroutineDispatcher()

    internal val ggufInference: GgufInference by lazy {
        GgufInference(
            context = context,
            userDispatcherProvider = { userInferenceDispatcher },
            backgroundDispatcherProvider = { backgroundTaskDispatcher }
        )
    }

    fun getActiveEngineType(): EngineType = activeEngineType

    fun getRuntimeBridgeSummary(): String {
        val meta = lastInspectedGgufMetadata
        val report = lastTranspilationResult
        return when {
            activeEngineType == EngineType.LITERT && report?.isNativeLiteRtGraphReady == true ->
                "LiteRT-LM Accelerated (gguf2litertlm Bundle: ${meta?.summaryLine() ?: "Active"})"
            activeEngineType == EngineType.GGUF && meta != null ->
                "GGUF Fast Runtime (${meta.summaryLine()}, Stage=${report?.stage ?: "NATIVE"})"
            activeEngineType == EngineType.GGUF ->
                "GGUF Fast Runtime (llama.cpp)"
            else ->
                "LiteRT-LM (.litertlm)"
        }
    }

    private fun createExecutorService(name: String, priority: Int) = Executors.newSingleThreadExecutor(object : ThreadFactory {
        override fun newThread(r: Runnable): Thread {
            return Thread(r, name).apply {
                this.priority = priority
            }
        }
    })

    suspend fun loadModel(
        modelPathOrUri: String,
        temperature: Double = 0.8,
        maxTokens: Int = 512,
        topK: Int = 40,
        topP: Double = 0.95,
        minP: Double = 0.05,
        repeatPenalty: Double = 1.1,
        contextLength: Int = 4096,
        cpuThreads: Int = 4,
        accelerator: String = "GPU",
        systemInstruction: String? = null,
        onProgress: (Float) -> Unit = {}
    ): ModelStatus = loadMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val resolvedInputPath = if (modelPathOrUri.startsWith("content://")) {
                    val uri = Uri.parse(modelPathOrUri)
                    copyUriToInternalStorage(uri, onProgress)
                } else {
                    modelPathOrUri
                }

                if (resolvedInputPath == null) {
                    return@withContext ModelStatus.Error("Failed to resolve model path from URI")
                }

                var finalPath: String = resolvedInputPath
                var detectedEngine = EngineType.detectFromPath(finalPath)

                if (detectedEngine == EngineType.GGUF) {
                    // Run gguf2litertlm transpiler bridge inspection & bundle resolution
                    val transpileReport = ggufTranspiler.transpileOrResolveBundle(
                        ggufPath = finalPath,
                        onProgress = { p -> onProgress(p * 0.25f) }
                    )
                    lastTranspilationResult = transpileReport
                    lastInspectedGgufMetadata = transpileReport.metadata

                    // If a full hardware-accelerated .litertlm graph bundle is ready, promote to LiteRT-LM execution!
                    if (transpileReport.success &&
                        transpileReport.isNativeLiteRtGraphReady &&
                        !transpileReport.outputLiteRtLmPath.isNullOrBlank()
                    ) {
                        android.util.Log.i(
                            "GemmaInference",
                            "gguf2litertlm bridge resolved executable .litertlm bundle: ${transpileReport.outputLiteRtLmPath}"
                        )
                        finalPath = transpileReport.outputLiteRtLmPath
                        detectedEngine = EngineType.LITERT
                    }
                } else {
                    lastInspectedGgufMetadata = null
                    lastTranspilationResult = null
                }

                if (detectedEngine == EngineType.GGUF) {
                    // Close LiteRT if active before switching to GGUF
                    if (engine != null) {
                        conversation?.close()
                        conversation = null
                        engine?.close()
                        engine = null
                    }
                    val hwBackend = HardwareBackend.fromName(accelerator)
                    val meta = lastInspectedGgufMetadata
                    val effectiveContextLen = if (meta != null && meta.contextLength > 0) {
                        contextLength.coerceAtMost(meta.contextLength).coerceAtLeast(maxTokens)
                    } else {
                        contextLength.coerceAtLeast(maxTokens)
                    }
                    val stopSeqs = meta?.stopTokens ?: emptyList()

                    val ggufStatus = ggufInference.loadModel(
                        config = ModelLoadConfig(
                            modelPath = finalPath,
                            accelerator = hwBackend,
                            contextLength = effectiveContextLen,
                            cpuThreads = cpuThreads,
                            samplingParams = SamplingParams(
                                temperature = temperature,
                                topK = topK,
                                topP = topP,
                                minP = minP,
                                repeatPenalty = repeatPenalty,
                                maxTokens = maxTokens,
                                stopSequences = stopSeqs
                            ),
                            systemInstruction = systemInstruction
                        ),
                        onProgress = onProgress
                    )
                    if (ggufStatus is ModelStatus.Ready) {
                        activeEngineType = EngineType.GGUF
                        currentModelPath = ggufInference.loadedModelPath ?: finalPath
                        currentAccelerator = accelerator
                        currentMaxTokens = ggufInference.currentMaxTokens
                    } else {
                        currentModelPath = null
                    }
                    return@withContext ggufStatus
                }

                // Close GGUF if active before loading LiteRT
                if (activeEngineType == EngineType.GGUF) {
                    ggufInference.closeInternal()
                    activeEngineType = EngineType.LITERT
                }

                // Skip if already loaded and same path/hardware (Re-init conversation with new params)
                if (engine != null && finalPath == currentModelPath && accelerator == currentAccelerator) {
                    resetConversation(temperature, maxTokens, topK, topP, minP, repeatPenalty, systemInstruction)
                    return@withContext ModelStatus.Ready
                }

                val modelFile = File(finalPath)
                if (!modelFile.exists()) {
                    currentModelPath = null
                    return@withContext ModelStatus.Error("Model file not found at $finalPath")
                }

                onProgress(1.0f)

                // Close existing session before re-init
                closeInternal()
                
                // PERFORMANCE: Trigger GC and hint for memory compaction before loading heavy models
                System.gc()

                // OPTIMIZATION: Check thermal status and RAM before selecting backend/config
                val thermalStatus = powerManager.currentThermalStatus
                val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memoryInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(memoryInfo)
                
                // Determine context window based on available RAM vs user preference
                val totalRamGb = memoryInfo.totalMem / (1024 * 1024 * 1024)
                val ramCappedMaxTokens = when {
                    totalRamGb >= 8 -> 4096
                    totalRamGb >= 4 -> 3072
                    else -> 2048 // Conservative for low-end devices
                }
                
                // Use user setting but never exceed RAM capabilities to prevent OOM
                val finalMaxTokens = if (maxTokens > ramCappedMaxTokens) ramCappedMaxTokens else maxTokens
                currentMaxTokens = finalMaxTokens

                // MULTI-STAGE INITIALIZATION: USER CHOICE -> FALLBACKS
                val backendsToTry = mutableListOf<Backend>()
                
                when (accelerator) {
                    "NPU" -> {
                        if (isNpuSupported()) {
                            backendsToTry.add(Backend.NPU(context.applicationInfo.nativeLibraryDir))
                        }
                        backendsToTry.add(Backend.GPU())
                        backendsToTry.add(Backend.CPU())
                    }
                    "GPU" -> {
                        if (thermalStatus < PowerManager.THERMAL_STATUS_SEVERE) {
                            backendsToTry.add(Backend.GPU())
                        }
                        backendsToTry.add(Backend.CPU())
                    }
                    else -> {
                        backendsToTry.add(Backend.CPU())
                    }
                }

                var lastError: Exception? = null
                var initSuccess = false

                for (trialBackend in backendsToTry) {
                    // Audio-capable models need an initialized audio executor before accepting WAV
                    // inputs. Text-only models fall back to the default configuration if their
                    // model package has no audio encoder.
                    for (audioBackend in listOf<Backend?>(Backend.CPU(), null)) {
                        val config = EngineConfig(
                            modelPath = finalPath,
                            backend = trialBackend,
                            audioBackend = audioBackend,
                            cacheDir = context.cacheDir.path,
                            maxNumTokens = finalMaxTokens
                        )

                        // CRITICAL FIX: Initialization MUST happen on Dispatchers.IO.
                        // PERFORMANCE: Use lowest priority to avoid starving UI thread during heavy mmap.
                        val result = withContext(Dispatchers.IO) {
                            var attemptedEngine: Engine? = null
                            try {
                                Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
                                android.util.Log.d(
                                    "GemmaInference",
                                    "Initializing engine with backend: $trialBackend, audio backend: ${audioBackend ?: "disabled"}"
                                )
                                val newEngine = Engine(config)
                                attemptedEngine = newEngine
                                newEngine.initialize()
                                android.util.Log.d("GemmaInference", "Engine initialized successfully. Verifying conversation creation...")

                                // CRITICAL: Try to create an initial conversation to ensure KV cache allocation succeeds.
                                val conversationConfig = ConversationConfig(
                                    systemInstruction = systemInstruction?.let { Contents.of(it) },
                                    samplerConfig = SamplerConfig(
                                        temperature = temperature,
                                        topK = topK,
                                        topP = topP,
                                        seed = 0
                                    )
                                )
                                val testConversation = newEngine.createConversation(conversationConfig)
                                testConversation.close()

                                android.util.Log.d("GemmaInference", "Engine and Conversation verified for $trialBackend")
                                engine = newEngine
                                hasAudioExecutor = audioBackend != null
                                true
                            } catch (e: Exception) {
                                runCatching { attemptedEngine?.close() }
                                android.util.Log.e(
                                    "GemmaInference",
                                    "Validation failed for backend $trialBackend with audio backend ${audioBackend ?: "disabled"}: ${e.message}",
                                    e
                                )
                                lastError = e
                                false
                            }
                        }

                        if (result) {
                            initSuccess = true
                            break
                        }
                    }

                    if (initSuccess) break
                }

                if (!initSuccess) {
                    currentModelPath = null
                    return@withContext ModelStatus.Error("AI Engine initialization failed: ${lastError?.message ?: "Unknown error"}")
                }

                currentModelPath = finalPath
                currentAccelerator = accelerator
                activeEngineType = EngineType.LITERT

                resetConversation(temperature, maxTokens, topK, topP, minP, repeatPenalty, systemInstruction)
                ModelStatus.Ready
            } catch (e: Exception) {
                currentModelPath = null
                ModelStatus.Error("Failed to load model: ${e.message}")
            }
        }
    }

    private fun copyUriToInternalStorage(uri: Uri, onProgress: (Float) -> Unit): String? {
        val targetFileName = if (uri.toString().lowercase().contains(".gguf")) {
            "model.gguf"
        } else {
            "model.litertlm"
        }
        return try {
            val destinationFile = File(context.filesDir, targetFileName)
            
            // OPTIMIZATION: Use FileChannel transferTo for zero-copy I/O throughput
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(destinationFile).use { output ->
                        val inputChannel = input.channel
                        val outputChannel = output.channel
                        val size = inputChannel.size()
                        var transferred = 0L
                        val chunkSize = 8L * 1024L * 1024L // 8MB chunks for high-speed transfer
                        
                        while (transferred < size) {
                            val count = inputChannel.transferTo(transferred, chunkSize, outputChannel)
                            if (count <= 0) break
                            transferred += count
                            onProgress(transferred.toFloat() / size * 0.99f)
                        }
                    }
                }
            }
            destinationFile.absolutePath
        } catch (e: Exception) {
            // Fallback for URIs that don't support PFD
            try {
                val destinationFile = File(context.filesDir, targetFileName)
                val inputStream = context.contentResolver.openInputStream(uri) ?: return null
                val fileSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L

                val outputStream = FileOutputStream(destinationFile)
                val buffer = ByteArray(1024 * 1024)
                var bytesCopied = 0L
                var bytesRead: Int
                
                inputStream.use { input ->
                    outputStream.use { output ->
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            bytesCopied += bytesRead
                            if (fileSize > 0) {
                                val progress = (bytesCopied.toFloat() / fileSize) * 0.99f
                                onProgress(progress)
                            }
                        }
                    }
                }
                destinationFile.absolutePath
            } catch (e: Exception) {
                null
            }
        }
    }

    fun sendMessage(
        text: String,
        imageUri: String? = null,
        audioUri: String? = null
    ): Flow<String>? {
        if (activeEngineType == EngineType.GGUF) {
            return ggufInference.sendMessage(
                UserTurnInput(
                    formattedPrompt = text,
                    imageUri = imageUri,
                    audioUri = audioUri
                )
            )
        }

        check(audioUri == null || hasAudioExecutor) {
            "The selected LiteRT model bundle has no audio encoder. Use a model bundle with audio input support, or provide a text transcript."
        }

        val contents = mutableListOf<Content>()
        
        // OPTIMIZED: sendMessage now focuses strictly on the active turn.
        // History and System instructions are managed by the KV cache.
        val promptStart = buildString {
            append("<start_of_turn>user\n")
            append(text).append("\n")
        }
        
        contents.add(Content.Text(promptStart))
        
        imageUri?.let { uriString ->
            val localPath = resolveMediaUri(Uri.parse(uriString), "image")
            if (localPath != null) {
                contents.add(Content.ImageFile(localPath))
            }
        }
        
        audioUri?.let { uriString ->
            val localPath = resolveMediaUri(Uri.parse(uriString), "audio")
            if (localPath != null) {
                contents.add(Content.AudioFile(localPath))
            }
        }

        // Close the turn and open the model response
        contents.add(Content.Text("\n<end_of_turn>\n<start_of_turn>model\n"))

        if (contents.isEmpty()) return null

        val message = Message.user(Contents.of(contents))
        return conversation?.sendMessageAsync(message)
            ?.onEach { 
                checkThermalAndThrottle()
            }
            ?.map { responseMessage ->
                val contentsList = responseMessage.contents.contents
                var textResult = ""
                for (content in contentsList) {
                    if (content is Content.Text) {
                        textResult += content.text
                    }
                }
                // Clean the output: remove only the specific '***' prefix if present, 
                // but preserve all other whitespace and prose formatting.
                textResult.removePrefix("***")
            }
            ?.flowOn(userInferenceDispatcher)
    }

    /**
     * Dedicated stateless pipeline for Agentic Workspace workflows.
     * Uses a temporary Conversation instance to prevent corrupting main chat KV cache memory.
     */
    fun sendAgenticMessage(
        fullPrompt: String,
        systemPrompt: String? = null,
        temperature: Double = 0.2,
        topK: Int = 1,
        topP: Double = 0.95
    ): Flow<String>? {
        if (activeEngineType == EngineType.GGUF) {
            return ggufInference.statelessGenerate(
                StatelessGenerationRequest(
                    prompt = fullPrompt,
                    systemPrompt = systemPrompt,
                    samplingParams = SamplingParams(
                        temperature = temperature,
                        topK = topK,
                        topP = topP
                    )
                )
            )
        }

        val currentEngine = engine ?: return null
        return kotlinx.coroutines.flow.flow {
            var agentConversation: Conversation? = null
            try {
                val conversationConfig = ConversationConfig(
                    systemInstruction = systemPrompt?.let { Contents.of(it) },
                    samplerConfig = SamplerConfig(
                        temperature = temperature,
                        topK = topK,
                        topP = topP,
                        seed = 0
                    )
                )
                agentConversation = currentEngine.createConversation(conversationConfig)

                val promptText = buildString {
                    append("<start_of_turn>user\n")
                    append(fullPrompt).append("\n")
                    append("<end_of_turn>\n<start_of_turn>model\n")
                }

                val message = Message.user(Contents.of(promptText))

                agentConversation.sendMessageAsync(message)
                    .onEach { checkThermalAndThrottle() }
                    .map { responseMessage ->
                        var textResult = ""
                        for (content in responseMessage.contents.contents) {
                            if (content is Content.Text) {
                                textResult += content.text
                            }
                        }
                        textResult.removePrefix("***")
                    }
                    .collect { token ->
                        emit(token)
                    }
            } finally {
                agentConversation?.close()
            }
        }.flowOn(userInferenceDispatcher)
    }

    private suspend fun checkThermalAndThrottle() {
        val status = powerManager.currentThermalStatus
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
            delay(500) // Inject cooling delay
        } else if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
            delay(100) // Light throttling
        } else {
            // OPTIMIZATION: Yield more frequently even in normal thermal states
            // to allow the EGL producer (UI thread) to signal its fences and refresh buffers.
            delay(8)
        }
    }

    private fun resolveMediaUri(uri: Uri, type: String): String? {
        if (uri.scheme != "content") return uri.path
        
        return try {
            val extension = if (type == "image") "jpg" else "wav"
            val tempFile = File(context.cacheDir, "${type}_${System.currentTimeMillis()}.$extension")
            
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val inputChannel = input.channel
                        val outputChannel = output.channel
                        inputChannel.transferTo(0, inputChannel.size(), outputChannel)
                    }
                }
            }
            tempFile.absolutePath
        } catch (e: Exception) {
            // Fallback for URIs that don't support PFD
            try {
                val extension = if (type == "image") "jpg" else "wav"
                val tempFile = File(context.cacheDir, "${type}_fallback_${System.currentTimeMillis()}.$extension")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
                tempFile.absolutePath
            } catch (e: Exception) {
                null
            }
        }
    }

    suspend fun resetConversation(
        temperature: Double = 0.8,
        maxTokens: Int = 512,
        topK: Int = 40,
        topP: Double = 0.95,
        minP: Double = 0.05,
        repeatPenalty: Double = 1.1,
        systemInstruction: String? = null
    ) = withContext(Dispatchers.IO) {
        if (activeEngineType == EngineType.GGUF) {
            ggufInference.resetConversation(
                params = SamplingParams(
                    temperature = temperature,
                    topK = topK,
                    topP = topP,
                    minP = minP,
                    repeatPenalty = repeatPenalty,
                    maxTokens = maxTokens,
                    stopSequences = lastInspectedGgufMetadata?.stopTokens ?: emptyList()
                ),
                systemInstruction = systemInstruction
            )
            return@withContext
        }

        try {
            conversation?.close()
            conversation = null
            
            engine?.let { e ->
                android.util.Log.d("GemmaInference", "Creating conversation with maxTokens=$maxTokens, topK=$topK")
                var currentTopK = topK
                var retryCount = 0
                val maxRetries = 1

                while (retryCount <= maxRetries) {
                    try {
                        val conversationConfig = ConversationConfig(
                            systemInstruction = systemInstruction?.let { Contents.of(it) },
                            samplerConfig = SamplerConfig(
                                temperature = temperature,
                                topK = currentTopK,
                                topP = topP,
                                seed = 0
                            )
                        )
                        conversation = e.createConversation(conversationConfig)
                        android.util.Log.d("GemmaInference", "Conversation created successfully with topK=$currentTopK")
                        break
                    } catch (e: Exception) {
                        val isTopKError = e.message?.contains("Top-K", ignoreCase = true) == true || 
                                          e.message?.contains("INVALID_ARGUMENT", ignoreCase = true) == true
                        
                        if (isTopKError && currentTopK > 1 && retryCount < maxRetries) {
                            android.util.Log.w("GemmaInference", "Top-K=$currentTopK failed. Retrying with Top-K=1 for hardware compatibility.")
                            currentTopK = 1
                            retryCount++
                        } else {
                            throw e
                        }
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("GemmaInference", "Failed to reset conversation: ${e.message}", e)
        }
    }

    suspend fun summarize(textToSummarize: String): String? = withContext(backgroundTaskDispatcher) {
        android.util.Log.d("GemmaInference", "Summarization task started. Waiting for loadMutex...")
        loadMutex.withLock {
            summarizeInternal(textToSummarize)
        }
    }

    /** Produces a concise transcript continuity note without using or changing the RAG pipeline. */
    suspend fun summarizeConversationContext(
        prompt: String,
        maxOutputTokens: Int = 384,
        maxCharacters: Int = ConversationContextCompactor.MAX_DIGEST_CHARS
    ): String? = withContext(backgroundTaskDispatcher) {
        loadMutex.withLock {
            val result = StringBuilder()
            if (activeEngineType == EngineType.GGUF) {
                val flow = ggufInference.statelessGenerate(
                    StatelessGenerationRequest(
                        prompt = prompt,
                        samplingParams = SamplingParams(
                            temperature = 0.1,
                            topK = 1,
                            topP = 1.0,
                            maxTokens = maxOutputTokens.coerceIn(
                                64,
                                ConversationContextCompactor.MAX_DIGEST_GENERATION_TOKENS
                            )
                        )
                    )
                ) ?: return@withLock null
                flow.collect { result.append(it) }
            } else {
                val currentEngine = engine ?: return@withLock null
                var temporaryConversation: Conversation? = null
                try {
                    temporaryConversation = currentEngine.createConversation(
                        ConversationConfig(
                            samplerConfig = SamplerConfig(temperature = 0.1, topK = 1, topP = 1.0, seed = 0)
                        )
                    )
                    temporaryConversation.sendMessageAsync(prompt).collect { message ->
                        message.contents.contents.forEach { content ->
                            if (content is Content.Text) result.append(content.text)
                        }
                    }
                } finally {
                    temporaryConversation?.close()
                }
            }
            result.toString()
                .replace(Regex("(?is)<think>.*?</think>"), "")
                .replace(Regex("""(?is)<\|.*?\|>"""), "")
                .trim()
                .take(maxCharacters.coerceIn(1, ConversationContextCompactor.MAX_DIGEST_CHARS))
                .ifBlank { null }
        }
    }

    internal suspend fun summarizeInternal(textToSummarize: String): String? {
        val prompt = LtmConsolidator.buildInitialExtractionPrompt(textToSummarize)

        if (activeEngineType == EngineType.GGUF) {
            return try {
                val flow = ggufInference.statelessGenerate(
                    StatelessGenerationRequest(
                        prompt = prompt,
                        samplingParams = SamplingParams(temperature = 0.1, topK = 1, topP = 1.0, maxTokens = 512)
                    )
                ) ?: return null
                val result = StringBuilder()
                flow.collect { token -> result.append(token) }
                val normalized = LtmConsolidator.normalizeAndDeduplicateLtm(result.toString())
                normalized.ifEmpty { null }
            } catch (e: Exception) {
                android.util.Log.e("GemmaInference", "GGUF Summarization failed", e)
                null
            }
        }

        val currentEngine = engine ?: return null
        android.util.Log.d("GemmaInference", "Summarization task running (preserving active conversation KV cache)...")

        var tempConversation: Conversation? = null
        return try {
            tempConversation = currentEngine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(temperature = 0.1, topK = 1, topP = 1.0, seed = 0)
                )
            )
            
            val result = StringBuilder()
            tempConversation.sendMessageAsync(prompt).collect { message ->
                val contentsList = message.contents.contents
                for (content in contentsList) {
                    if (content is Content.Text) {
                        result.append(content.text)
                    }
                }
            }
            android.util.Log.d("GemmaInference", "Summarization complete.")
            val normalized = LtmConsolidator.normalizeAndDeduplicateLtm(result.toString())
            normalized.ifEmpty { null }
        } catch (e: Exception) {
            android.util.Log.e("GemmaInference", "Summarization failed", e)
            null
        } finally {
            tempConversation?.close()
        }
    }

    /**
     * PROCESS B: Recursive Condensation.
     * Merges current Long-Term Memory with new segments into a single high-density core.
     */
    suspend fun distillMemory(currentLtm: String, newSegment: String): String? = withContext(backgroundTaskDispatcher) {
        android.util.Log.d("GemmaInference", "DistillMemory task started. Waiting for loadMutex...")
        loadMutex.withLock {
            distillMemoryInternal(currentLtm, newSegment)
        }
    }

    internal suspend fun distillMemoryInternal(currentLtm: String, newSegment: String): String? {
        val prompt = LtmConsolidator.buildConsolidationPrompt(currentLtm, newSegment)

        if (activeEngineType == EngineType.GGUF) {
            return try {
                val flow = ggufInference.statelessGenerate(
                    StatelessGenerationRequest(
                        prompt = prompt,
                        samplingParams = SamplingParams(temperature = 0.1, topK = 1, topP = 1.0, maxTokens = 512)
                    )
                ) ?: return null
                val result = StringBuilder()
                flow.collect { token -> result.append(token) }
                val normalized = LtmConsolidator.normalizeAndDeduplicateLtm(
                    rawModelOutput = result.toString(),
                    existingLtmFallback = currentLtm
                )
                normalized.ifEmpty { null }
            } catch (e: Exception) {
                android.util.Log.e("GemmaInference", "GGUF DistillMemory failed", e)
                null
            }
        }

        val currentEngine = engine ?: return null
        android.util.Log.d("GemmaInference", "DistillMemory task running (preserving active conversation KV cache)...")

        var tempConversation: Conversation? = null
        return try {
            tempConversation = currentEngine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(temperature = 0.1, topK = 1, topP = 1.0, seed = 0)
                )
            )
            
            val result = StringBuilder()
            tempConversation.sendMessageAsync(prompt).collect { message ->
                val contentsList = message.contents.contents
                for (content in contentsList) {
                    if (content is Content.Text) {
                        result.append(content.text)
                    }
                }
            }
            android.util.Log.d("GemmaInference", "DistillMemory complete.")
            val normalized = LtmConsolidator.normalizeAndDeduplicateLtm(
                rawModelOutput = result.toString(),
                existingLtmFallback = currentLtm
            )
            normalized.ifEmpty { null }
        } catch (e: Exception) {
            android.util.Log.e("GemmaInference", "DistillMemory failed", e)
            null
        } finally {
            tempConversation?.close()
        }
    }

    /**
     * Runs the LTM extraction or consolidation prompt in an isolated temporary conversation
     * (preserving the active chat KV cache) and returns the raw model output so `ChatRepository`
     * can execute `ADD` / `UPDATE` / `DELETE` / `NOOP` operations directly against `LtmFactEntity` rows.
     */
    internal suspend fun generateRawLtmOperationsInternal(
        currentLtm: String,
        newSegment: String
    ): String? {
        val promptTokenLimit = ConversationBudgetPolicy.inputTokenLimit(
            contextLimit = currentMaxTokens,
            generationReserve = ConversationBudgetPolicy.generationReserve(
                contextLimit = currentMaxTokens,
                configuredGenerationTokens = 512,
                isGguf = activeEngineType == EngineType.GGUF
            )
        )
        val prompt = if (currentLtm.isNotBlank()) {
            LtmConsolidator.buildBudgetedConsolidationPrompt(
                rankedExistingFacts = currentLtm.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList(),
                newSegment = newSegment,
                maxTokens = promptTokenLimit,
                estimateTokens = ::estimateTokens
            )
        } else {
            LtmConsolidator.buildBudgetedInitialExtractionPrompt(
                conversationSegment = newSegment,
                maxTokens = promptTokenLimit,
                estimateTokens = ::estimateTokens
            )
        }

        if (activeEngineType == EngineType.GGUF) {
            return try {
                val flow = ggufInference.statelessGenerate(
                    StatelessGenerationRequest(
                        prompt = prompt,
                        samplingParams = SamplingParams(temperature = 0.1, topK = 1, topP = 1.0, maxTokens = 512)
                    )
                ) ?: return null
                val result = StringBuilder()
                flow.collect { token -> result.append(token) }
                result.toString().ifBlank { null }
            } catch (e: Exception) {
                android.util.Log.e("GemmaInference", "GGUF LTM operation extraction failed", e)
                null
            }
        }

        val currentEngine = engine ?: return null
        var tempConversation: Conversation? = null
        return try {
            tempConversation = currentEngine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(temperature = 0.1, topK = 1, topP = 1.0, seed = 0)
                )
            )
            val result = StringBuilder()
            tempConversation.sendMessageAsync(prompt).collect { message ->
                val contentsList = message.contents.contents
                for (content in contentsList) {
                    if (content is Content.Text) {
                        result.append(content.text)
                    }
                }
            }
            result.toString().ifBlank { null }
        } catch (e: Exception) {
            android.util.Log.e("GemmaInference", "LTM operation extraction failed", e)
            null
        } finally {
            tempConversation?.close()
        }
    }

    internal suspend fun runStatelessPromptForDebug(
        prompt: String,
        temperature: Double = 0.2,
        topK: Int = 20,
        topP: Double = 0.9,
        maxOutputTokens: Int = 256
    ): Map<String, String> = withContext(userInferenceDispatcher) {
        val startedAt = System.currentTimeMillis()
        if (currentModelPath == null) {
            return@withContext mapOf("ok" to "false", "error" to "No model loaded")
        }
        if (activeEngineType == EngineType.GGUF) {
            return@withContext try {
                val flow = ggufInference.statelessGenerate(
                    StatelessGenerationRequest(
                        prompt = prompt,
                        samplingParams = SamplingParams(
                            temperature = temperature,
                            topK = topK,
                            topP = topP,
                            maxTokens = maxOutputTokens
                        )
                    )
                ) ?: return@withContext mapOf("ok" to "false", "error" to "GGUF statelessGenerate returned null")
                val out = StringBuilder()
                flow.collect { out.append(it) }
                mapOf(
                    "ok" to "true",
                    "engine" to "GGUF",
                    "durationMs" to (System.currentTimeMillis() - startedAt).toString(),
                    "output" to out.toString()
                )
            } catch (e: Exception) {
                mapOf("ok" to "false", "error" to (e.message ?: "GGUF generation failed"))
            }
        }
        val currentEngine = engine ?: return@withContext mapOf("ok" to "false", "error" to "LiteRT engine null")
        var tempConversation: Conversation? = null
        try {
            tempConversation = currentEngine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(temperature = temperature, topK = topK, topP = topP, seed = 0)
                )
            )
            val out = StringBuilder()
            tempConversation.sendMessageAsync(prompt).collect { msg ->
                for (content in msg.contents.contents) {
                    if (content is Content.Text) out.append(content.text)
                }
            }
            mapOf(
                "ok" to "true",
                "engine" to "LITERT",
                "durationMs" to (System.currentTimeMillis() - startedAt).toString(),
                "output" to out.toString()
            )
        } catch (e: Exception) {
            mapOf("ok" to "false", "error" to (e.message ?: "LiteRT generation failed"))
        } finally {
            tempConversation?.close()
        }
    }

    fun getLoadedModelPath(): String? = currentModelPath

    fun isConversationActive(): Boolean {
        return if (activeEngineType == EngineType.GGUF) {
            ggufInference.isConversationActive
        } else {
            conversation != null
        }
    }

    suspend fun close() = loadMutex.withLock {
        closeInternal()
    }

    private fun closeInternal() {
        ggufInference.closeInternal()
        activeEngineType = EngineType.LITERT
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
        currentModelPath = null
        hasAudioExecutor = false
        
        // SHUTDOWN EXECUTORS: Rebuild dispatchers on next load to ensure fresh threads
        userInferenceExecutor.shutdown()
        backgroundTaskExecutor.shutdown()

        userInferenceExecutor = createExecutorService("gemma-user-inference", Thread.MAX_PRIORITY)
        backgroundTaskExecutor = createExecutorService("gemma-background-task", Thread.NORM_PRIORITY)
        
        userInferenceDispatcher = userInferenceExecutor.asCoroutineDispatcher()
        backgroundTaskDispatcher = backgroundTaskExecutor.asCoroutineDispatcher()
    }

    fun cleanupMediaCache() {
        try {
            val cacheFiles = context.cacheDir.listFiles()
            cacheFiles?.filter { file ->
                file.name.contains("image_") || 
                file.name.contains("audio_") || 
                file.name.contains("camera_capture_")
            }?.forEach { it.delete() }
        } catch (e: Exception) {
            // No-op
        }
    }

    /** Native LiteRT occupancy when a conversation is active; GGUF uses its engine estimate. */
    fun currentConversationTokenCount(): Int? {
        if (activeEngineType != EngineType.LITERT) return null
        return runCatching { conversation?.getTokenCount()?.takeIf { it > 0 } }.getOrNull()
    }

    fun estimateTokens(text: String): Int {
        if (activeEngineType == EngineType.GGUF) {
            return ggufInference.estimateTokens(text)
        }
        // Rough estimate: 3 characters per token for English
        val rawEstimate = (text.length / 3) + 1
        // Apply a 10% safety buffer to account for dense text or code snippets
        return (rawEstimate * 1.1).toInt()
    }
}
