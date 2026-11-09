package com.birkneo.Renai.ai.engine

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import com.birkneo.Renai.ai.ModelStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Native GGUF inference engine powered by `llama.cpp` via [LlamaBridge].
 * Supports ARM KleidiAI + NEON/FP16/DotProd CPU acceleration, GPU layer offloading,
 * 16KB-aligned `mmap`, KV-cache-preserving main chat (`seq_id = 0`), and isolated
 * stateless generation (`seq_id = 1`) for LTM consolidation and Workspace ReAct agent steps.
 */
class GgufInference(
    private val context: Context,
    private val userDispatcherProvider: () -> CoroutineDispatcher,
    private val backgroundDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Default }
) : LlmInferenceEngine {

    override val engineType: EngineType = EngineType.GGUF

    private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.NotLoaded)
    override val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    @Volatile
    private var nativeHandle: Long = 0L

    @Volatile
    private var currentPath: String? = null

    @Volatile
    private var currentHardware: HardwareBackend = HardwareBackend.CPU

    @Volatile
    private var currentThreads: Int = 4

    @Volatile
    private var activeSamplingParams: SamplingParams = SamplingParams()

    @Volatile
    override var currentMaxTokens: Int = 4096
        private set

    @Volatile
    override var isConversationActive: Boolean = false
        private set

    override val loadedModelPath: String?
        get() = currentPath

    private val powerManager by lazy { context.getSystemService(Context.POWER_SERVICE) as PowerManager }

    override suspend fun loadModel(
        config: ModelLoadConfig,
        onProgress: (Float) -> Unit
    ): ModelStatus = withContext(Dispatchers.IO) {
        try {
            _modelStatus.value = ModelStatus.Loading(0.05f)
            onProgress(0.05f)

            val resolvedPath = if (config.modelPath.startsWith("content://")) {
                copyUriToInternalGguf(Uri.parse(config.modelPath), onProgress)
            } else {
                config.modelPath
            }

            if (resolvedPath == null) {
                val err = ModelStatus.Error("Failed to resolve GGUF model path from URI")
                _modelStatus.value = err
                return@withContext err
            }

            val modelFile = File(resolvedPath)
            if (!modelFile.exists()) {
                currentPath = null
                val err = ModelStatus.Error("GGUF model file not found at $resolvedPath")
                _modelStatus.value = err
                return@withContext err
            }

            // Reuse existing native session if same model, hardware, context length, and threads
            if (nativeHandle != 0L &&
                resolvedPath == currentPath &&
                config.accelerator == currentHardware &&
                config.cpuThreads == currentThreads &&
                config.contextLength == currentMaxTokens
            ) {
                resetConversation(config.samplingParams, config.systemInstruction)
                onProgress(1.0f)
                _modelStatus.value = ModelStatus.Ready
                return@withContext ModelStatus.Ready
            }

            closeInternal()
            System.gc()

            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memoryInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memoryInfo)
            val totalRamGb = memoryInfo.totalMem / (1024L * 1024L * 1024L)

            val ramCapCtx = when {
                totalRamGb >= 10 -> 8192
                totalRamGb >= 6 -> 4096
                else -> 2048
            }
            val effectiveCtx = config.contextLength.coerceIn(512, ramCapCtx)
            currentMaxTokens = effectiveCtx

            val nGpuLayers = when (config.accelerator) {
                HardwareBackend.GPU, HardwareBackend.NPU -> 99
                HardwareBackend.CPU -> 0
            }
            val safeThreads = config.cpuThreads.coerceIn(1, 8)

            onProgress(0.5f)
            _modelStatus.value = ModelStatus.Loading(0.5f)

            if (!LlamaBridge.isAvailable()) {
                val err = ModelStatus.Error("Native GGUF engine (librenai_gguf.so) is not available on this device")
                _modelStatus.value = err
                return@withContext err
            }

            val handle = LlamaBridge.initModel(
                modelPath = resolvedPath,
                nGpuLayers = nGpuLayers,
                nCtx = effectiveCtx,
                nThreads = safeThreads,
                useMmap = true
            )

            if (handle == 0L) {
                currentPath = null
                val err = ModelStatus.Error("Failed to initialize GGUF model with llama.cpp")
                _modelStatus.value = err
                return@withContext err
            }

            nativeHandle = handle
            currentPath = resolvedPath
            currentHardware = config.accelerator
            currentThreads = safeThreads
            activeSamplingParams = config.samplingParams

            resetConversation(config.samplingParams, config.systemInstruction)
            onProgress(1.0f)
            _modelStatus.value = ModelStatus.Ready
            ModelStatus.Ready
        } catch (e: Exception) {
            Log.e("GgufInference", "Error loading GGUF model: ${e.message}", e)
            currentPath = null
            val err = ModelStatus.Error("GGUF load failed: ${e.message}")
            _modelStatus.value = err
            err
        }
    }

    override fun sendMessage(turn: UserTurnInput): Flow<String>? {
        val handle = nativeHandle
        if (handle == 0L) return null

        val maxGenTokens = activeSamplingParams.maxTokens.coerceIn(128, currentMaxTokens / 2)

        return channelFlow {
            withContext(userDispatcherProvider()) {
                LlamaBridge.generateStream(
                    handle = handle,
                    prompt = turn.formattedPrompt,
                    maxTokens = maxGenTokens,
                    stateless = false,
                    callback = object : LlamaBridge.StreamCallback {
                        override fun onToken(tokenPiece: String): Boolean {
                            if (!isActive) return false
                            val cleaned = tokenPiece.removePrefix("***")
                            if (cleaned.isNotEmpty()) {
                                trySend(cleaned)
                            }
                            return isActive
                        }
                    }
                )
                isConversationActive = true
            }
        }
    }

    override fun statelessGenerate(request: StatelessGenerationRequest): Flow<String>? {
        val handle = nativeHandle
        if (handle == 0L) return null

        val combinedPrompt = if (!request.systemPrompt.isNullOrBlank()) {
            "<start_of_turn>system\n${request.systemPrompt}\n<end_of_turn>\n<start_of_turn>user\n${request.prompt}\n<end_of_turn>\n<start_of_turn>model\n"
        } else {
            request.prompt
        }

        val maxGenTokens = request.samplingParams.maxTokens.coerceIn(128, currentMaxTokens / 2)

        return channelFlow {
            withContext(backgroundDispatcherProvider()) {
                // Apply temporary sampling parameters for deterministic stateless runs (e.g. LTM / Agent)
                LlamaBridge.configureSampling(
                    handle = handle,
                    temperature = request.samplingParams.temperature.toFloat(),
                    topK = request.samplingParams.topK,
                    topP = request.samplingParams.topP.toFloat(),
                    minP = request.samplingParams.minP.toFloat(),
                    repeatPenalty = request.samplingParams.repeatPenalty.toFloat()
                )
                try {
                    LlamaBridge.generateStream(
                        handle = handle,
                        prompt = combinedPrompt,
                        maxTokens = maxGenTokens,
                        stateless = true,
                        callback = object : LlamaBridge.StreamCallback {
                            override fun onToken(tokenPiece: String): Boolean {
                                if (!isActive) return false
                                val cleaned = tokenPiece.removePrefix("***")
                                if (cleaned.isNotEmpty()) {
                                    trySend(cleaned)
                                }
                                return isActive
                            }
                        }
                    )
                } finally {
                    // Restore main conversation sampling parameters
                    LlamaBridge.configureSampling(
                        handle = handle,
                        temperature = activeSamplingParams.temperature.toFloat(),
                        topK = activeSamplingParams.topK,
                        topP = activeSamplingParams.topP.toFloat(),
                        minP = activeSamplingParams.minP.toFloat(),
                        repeatPenalty = activeSamplingParams.repeatPenalty.toFloat()
                    )
                }
            }
        }
    }

    override suspend fun resetConversation(
        params: SamplingParams,
        systemInstruction: String?
    ) = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        if (handle == 0L) return@withContext
        activeSamplingParams = params
        LlamaBridge.configureSampling(
            handle = handle,
            temperature = params.temperature.toFloat(),
            topK = params.topK,
            topP = params.topP.toFloat(),
            minP = params.minP.toFloat(),
            repeatPenalty = params.repeatPenalty.toFloat()
        )
        LlamaBridge.resetConversation(handle, systemInstruction)
        isConversationActive = true
    }

    override fun estimateTokens(text: String): Int {
        val handle = nativeHandle
        if (handle != 0L) {
            return LlamaBridge.countTokens(handle, text)
        }
        return ((text.length / 3) + 1)
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        closeInternal()
    }

    internal fun closeInternal() {
        val handle = nativeHandle
        nativeHandle = 0L
        currentPath = null
        isConversationActive = false
        _modelStatus.value = ModelStatus.NotLoaded
        if (handle != 0L) {
            LlamaBridge.freeModel(handle)
        }
    }

    private suspend fun checkThermalAndThrottle() {
        val status = powerManager.currentThermalStatus
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
            delay(400)
        } else if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
            delay(80)
        } else {
            delay(6)
        }
    }

    private fun copyUriToInternalGguf(uri: Uri, onProgress: (Float) -> Unit): String? {
        return try {
            val destinationFile = File(context.filesDir, "imported_model.gguf")
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(destinationFile).use { output ->
                        val inputChannel = input.channel
                        val outputChannel = output.channel
                        val size = inputChannel.size()
                        var transferred = 0L
                        val chunkSize = 8L * 1024L * 1024L
                        while (transferred < size) {
                            val count = inputChannel.transferTo(transferred, chunkSize, outputChannel)
                            if (count <= 0) break
                            transferred += count
                            onProgress((transferred.toFloat() / size) * 0.45f)
                        }
                    }
                }
            }
            destinationFile.absolutePath
        } catch (e: Exception) {
            try {
                val destinationFile = File(context.filesDir, "imported_model.gguf")
                val inputStream = context.contentResolver.openInputStream(uri) ?: return null
                inputStream.use { input ->
                    FileOutputStream(destinationFile).use { output ->
                        input.copyTo(output, bufferSize = 1024 * 1024)
                    }
                }
                destinationFile.absolutePath
            } catch (ex: Exception) {
                null
            }
        }
    }
}
