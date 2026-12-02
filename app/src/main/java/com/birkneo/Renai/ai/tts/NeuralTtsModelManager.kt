package com.birkneo.Renai.ai.tts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Available TTS Engine modes in Renai.
 */
enum class TtsEngineTier(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val approxSizeMb: Int,
    val modelUrl: String?,
    val modelFileName: String?
) {
    KOKORO_82M_INT8(
        id = "KOKORO_82M_INT8",
        displayName = "Kokoro-82M Neural (INT8)",
        subtitle = "82M StyleTTS 2 + ISTFTNet • Studio 24kHz Expressive Voice",
        approxSizeMb = 92,
        modelUrl = "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/onnx/model_quantized.onnx",
        modelFileName = "kokoro_82m_v1_int8.onnx"
    ),
    KITTEN_NANO_INT8(
        id = "KITTEN_NANO_INT8",
        displayName = "KittenTTS Nano 15M (INT8)",
        subtitle = "15M Micro StyleTTS 2 • Ultra-Fast 24kHz Lightweight Synthesis",
        approxSizeMb = 24,
        modelUrl = "https://huggingface.co/onnx-community/kitten-tts-nano-0.1-ONNX/resolve/main/onnx/model_quantized.onnx",
        modelFileName = "kitten_tts_nano_int8.onnx"
    ),
    SYSTEM_FALLBACK(
        id = "SYSTEM_FALLBACK",
        displayName = "Android System TTS",
        subtitle = "Built-in OS speech synthesizer (Zero download required)",
        approxSizeMb = 0,
        modelUrl = null,
        modelFileName = null
    );

    companion object {
        fun fromId(id: String?): TtsEngineTier {
            return entries.find { it.id.equals(id, ignoreCase = true) } ?: KOKORO_82M_INT8
        }
    }
}

/**
 * Curated Kokoro-82M / KittenTTS voice personas.
 */
enum class KokoroVoice(
    val id: String,
    val displayName: String,
    val badge: String,
    val description: String,
    val isMale: Boolean,
    val kittenVoiceId: String
) {
    AF_HEART(
        id = "af_heart",
        displayName = "Heart",
        badge = "Default • US Female",
        description = "Warm, expressive, natural conversational cadence",
        isMale = false,
        kittenVoiceId = "expr-voice-2-f"
    ),
    AM_FENRIR(
        id = "am_fenrir",
        displayName = "Fenrir",
        badge = "Deep • US Male",
        description = "Deep, resonant, confident voice",
        isMale = true,
        kittenVoiceId = "expr-voice-2-m"
    ),
    AF_BELLA(
        id = "af_bella",
        displayName = "Bella",
        badge = "US Female",
        description = "Crisp, articulate, studio-grade clarity",
        isMale = false,
        kittenVoiceId = "expr-voice-3-f"
    ),
    AF_NOVA(
        id = "af_nova",
        displayName = "Nova",
        badge = "US Female",
        description = "Energetic, bright, and responsive",
        isMale = false,
        kittenVoiceId = "expr-voice-4-f"
    ),
    AF_SKY(
        id = "af_sky",
        displayName = "Sky",
        badge = "US Female",
        description = "Calm, airy, and relaxed delivery",
        isMale = false,
        kittenVoiceId = "expr-voice-5-f"
    ),
    AM_ADAM(
        id = "am_adam",
        displayName = "Adam",
        badge = "US Male",
        description = "Balanced narrative voice for long explanations",
        isMale = true,
        kittenVoiceId = "expr-voice-3-m"
    ),
    AM_PUCK(
        id = "am_puck",
        displayName = "Puck",
        badge = "US Male",
        description = "Lively, upbeat, and quick-witted",
        isMale = true,
        kittenVoiceId = "expr-voice-4-m"
    ),
    BF_EMMA(
        id = "bf_emma",
        displayName = "Emma",
        badge = "UK Female",
        description = "Polished British RP pronunciation",
        isMale = false,
        kittenVoiceId = "expr-voice-2-f"
    ),
    BM_GEORGE(
        id = "bm_george",
        displayName = "George",
        badge = "UK Male",
        description = "Classic British baritone",
        isMale = true,
        kittenVoiceId = "expr-voice-5-m"
    );

    val kokoroUrl: String
        get() = "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/voices/$id.bin"

    val kittenUrl: String
        get() = "https://huggingface.co/onnx-community/kitten-tts-nano-0.1-ONNX/resolve/main/voices/$kittenVoiceId.bin"

    companion object {
        fun fromId(id: String?): KokoroVoice {
            return entries.find { it.id.equals(id, ignoreCase = true) } ?: AF_HEART
        }
    }
}

sealed class NeuralTtsModelStatus {
    object NotDownloaded : NeuralTtsModelStatus()
    data class Downloading(
        val tier: TtsEngineTier,
        val progress: Float,
        val stageLabel: String
    ) : NeuralTtsModelStatus()
    data class Ready(
        val tier: TtsEngineTier,
        val sizeBytes: Long,
        val hasFullLexicon: Boolean
    ) : NeuralTtsModelStatus()
    data class Error(val message: String) : NeuralTtsModelStatus()
}

/**
 * Manages downloading, caching, and style-vector blending for Kokoro-82M and KittenTTS Nano models,
 * voice `.bin` embeddings, and the Misaki US English lexicon (`lexicon-us-en.txt`).
 */
class NeuralTtsModelManager(context: Context) {

    private val ttsRootDir = File(context.applicationContext.filesDir, "neural_tts").apply {
        if (!exists()) mkdirs()
    }
    private val voicesDir = File(ttsRootDir, "voices").apply {
        if (!exists()) mkdirs()
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _status = MutableStateFlow<NeuralTtsModelStatus>(NeuralTtsModelStatus.NotDownloaded)
    val status: StateFlow<NeuralTtsModelStatus> = _status.asStateFlow()
    private val downloadCancellationRequested = AtomicBoolean(false)
    @Volatile private var activeDownloadCall: okhttp3.Call? = null
    private val downloadMutex = Mutex()

    // In-memory cache of loaded voice float vectors (`510 * 256` floats for Kokoro, or `256+` floats for Kitten)
    private val voiceCache = HashMap<String, FloatArray>()

    companion object {
        const val LEXICON_FILE_NAME = "lexicon-us-en.txt"
        const val LEXICON_URL = "https://huggingface.co/csukuangfj/kokoro-int8-multi-lang-v1_0/resolve/main/lexicon-us-en.txt"
        const val STYLE_DIM = 256
        private const val MAX_RANGE_REQUESTS = 32
    }

    fun getModelFile(tier: TtsEngineTier): File? {
        val fileName = tier.modelFileName ?: return null
        return File(ttsRootDir, fileName)
    }

    fun getLexiconFile(): File = File(ttsRootDir, LEXICON_FILE_NAME)

    fun getVoiceFile(tier: TtsEngineTier, voice: KokoroVoice): File {
        val prefix = if (tier == TtsEngineTier.KITTEN_NANO_INT8) "kitten_${voice.kittenVoiceId}" else "kokoro_${voice.id}"
        return File(voicesDir, "$prefix.bin")
    }

    fun cancelDownload() {
        downloadCancellationRequested.set(true)
        activeDownloadCall?.cancel()
    }

    fun isTierDownloaded(tier: TtsEngineTier): Boolean {
        if (tier == TtsEngineTier.SYSTEM_FALLBACK) return true
        val modelFile = getModelFile(tier) ?: return false
        return modelFile.exists() && modelFile.length() > 5_000_000L
    }

    fun refreshStatus(activeTier: TtsEngineTier) {
        if (activeTier == TtsEngineTier.SYSTEM_FALLBACK) {
            _status.value = NeuralTtsModelStatus.Ready(
                tier = TtsEngineTier.SYSTEM_FALLBACK,
                sizeBytes = 0L,
                hasFullLexicon = getLexiconFile().exists()
            )
            return
        }
        val current = _status.value
        if (current is NeuralTtsModelStatus.Downloading) return

        val modelFile = getModelFile(activeTier)
        if (modelFile != null && modelFile.exists() && modelFile.length() > 5_000_000L) {
            _status.value = NeuralTtsModelStatus.Ready(
                tier = activeTier,
                sizeBytes = modelFile.length(),
                hasFullLexicon = getLexiconFile().exists() && getLexiconFile().length() > 100_000L
            )
        } else {
            _status.value = NeuralTtsModelStatus.NotDownloaded
        }
    }

    /**
     * Downloads the neural TTS ONNX model, the Misaki 170k English lexicon, and default voice embeddings
     * (`af_heart` and `am_fenrir`) so Kokoro-82M / KittenTTS Nano works immediately offline.
     */
    suspend fun downloadModelBundle(
        tier: TtsEngineTier,
        primaryVoice: KokoroVoice = KokoroVoice.AF_HEART
    ): Result<File> = withContext(Dispatchers.IO) {
        if (tier == TtsEngineTier.SYSTEM_FALLBACK) {
            return@withContext Result.failure(IllegalArgumentException("System TTS does not require model download"))
        }

        val modelUrl = tier.modelUrl ?: return@withContext Result.failure(IllegalStateException("Missing model URL"))
        val targetModelFile = getModelFile(tier)!!

        downloadMutex.withLock {
            downloadCancellationRequested.set(false)
            try {
            // Step 1: Download Default Voices (Heart + Fenrir + Selected Voice)
            val voicesToFetch = linkedSetOf(KokoroVoice.AF_HEART, KokoroVoice.AM_FENRIR, primaryVoice)
            var vIndex = 0
            for (v in voicesToFetch) {
                vIndex++
                val vFile = getVoiceFile(tier, v)
                if (!vFile.exists() || vFile.length() < 512L) {
                    ensureDownloadNotCancelled(downloadCancellationRequested)
                    _status.value = NeuralTtsModelStatus.Downloading(
                        tier = tier,
                        progress = 0.02f * vIndex,
                        stageLabel = "Downloading voice persona (${v.displayName})..."
                    )
                    val url = if (tier == TtsEngineTier.KITTEN_NANO_INT8) v.kittenUrl else v.kokoroUrl
                    downloadFileWithProgress(url, vFile, downloadCancellationRequested) { _ -> }
                }
            }

            // Step 2: Download Misaki 170k US English Lexicon (`lexicon-us-en.txt`, 5.9 MB) if not cached
            val lexiconFile = getLexiconFile()
            if (!lexiconFile.exists() || lexiconFile.length() < 500_000L) {
                ensureDownloadNotCancelled(downloadCancellationRequested)
                _status.value = NeuralTtsModelStatus.Downloading(
                    tier = tier,
                    progress = 0.08f,
                    stageLabel = "Downloading Misaki IPA Lexicon (170k words)..."
                )
                runCatching {
                    downloadFileWithProgress(LEXICON_URL, lexiconFile, downloadCancellationRequested) { lexProgress ->
                        _status.value = NeuralTtsModelStatus.Downloading(
                            tier = tier,
                            progress = 0.08f + (lexProgress * 0.10f),
                            stageLabel = "Downloading Misaki IPA Lexicon (${(lexProgress * 100).toInt()}%)..."
                        )
                    }
                }
            }

            // Step 3: Download the ONNX Neural Model (`kokoro_82m_v1_int8.onnx` or `kitten_tts_nano_int8.onnx`)
            if (!targetModelFile.exists() || targetModelFile.length() < 5_000_000L) {
                ensureDownloadNotCancelled(downloadCancellationRequested)
                _status.value = NeuralTtsModelStatus.Downloading(
                    tier = tier,
                    progress = 0.18f,
                    stageLabel = "Downloading ${tier.displayName}..."
                )
                downloadFileWithProgress(modelUrl, targetModelFile, downloadCancellationRequested) { modelProgress ->
                    val overall = 0.18f + (modelProgress * 0.82f)
                    _status.value = NeuralTtsModelStatus.Downloading(
                        tier = tier,
                        progress = overall.coerceIn(0f, 0.99f),
                        stageLabel = "${tier.displayName} • ${(modelProgress * 100).toInt()}%"
                    )
                }
            }

            ensureDownloadNotCancelled(downloadCancellationRequested)
            _status.value = NeuralTtsModelStatus.Ready(
                tier = tier,
                sizeBytes = targetModelFile.length(),
                hasFullLexicon = lexiconFile.exists() && lexiconFile.length() > 100_000L
            )
            Result.success(targetModelFile)
            } catch (cancelled: CancellationException) {
                _status.value = NeuralTtsModelStatus.NotDownloaded
                refreshStatus(tier)
                throw cancelled
            } catch (e: Exception) {
                if (downloadCancellationRequested.get()) {
                    _status.value = NeuralTtsModelStatus.NotDownloaded
                    refreshStatus(tier)
                    throw CancellationException("Neural voice download cancelled.")
                }
                _status.value = NeuralTtsModelStatus.Error(e.message ?: "Failed to download neural TTS model")
                Result.failure(e)
            }
        }
    }

    /**
     * Ensures the requested voice `.bin` file is on disk (downloading it on-demand if needed)
     * and returns its `FloatArray` style embedding table.
     */
    suspend fun loadVoiceEmbedding(tier: TtsEngineTier, voice: KokoroVoice): FloatArray = withContext(Dispatchers.IO) {
        val cacheKey = "${tier.id}_${voice.id}"
        synchronized(voiceCache) {
            voiceCache[cacheKey]?.let { return@withContext it }
        }

        val voiceFile = getVoiceFile(tier, voice)
        if (!voiceFile.exists() || voiceFile.length() < 256L) {
            val url = if (tier == TtsEngineTier.KITTEN_NANO_INT8) voice.kittenUrl else voice.kokoroUrl
            downloadMutex.withLock {
                if (!voiceFile.exists() || voiceFile.length() < 256L) {
                    runCatching {
                        downloadFileWithProgress(url, voiceFile) {}
                    }
                }
            }
        }

        val floats = if (voiceFile.exists() && voiceFile.length() >= STYLE_DIM * 4) {
            val bytes = voiceFile.readBytes()
            val floatBuf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            FloatArray(floatBuf.remaining()).also { floatBuf.get(it) }
        } else {
            // Deterministic fallback style vector if offline & voice file wasn't pre-fetched
            FloatArray(STYLE_DIM) { idx ->
                kotlin.math.sin((idx + voice.ordinal * 17).toDouble() * 0.15).toFloat() * 0.12f
            }
        }

        synchronized(voiceCache) {
            voiceCache[cacheKey] = floats
        }
        floats
    }

    /**
     * Extracts the `[1, 256]` style vector for a given unpadded phoneme token length `tokenCount`,
     * optionally blending `primaryVoice` with `secondaryVoice` at `blendRatio` (`0.0f..1.0f`).
     */
    suspend fun resolveStyleVector(
        tier: TtsEngineTier,
        primaryVoice: KokoroVoice,
        secondaryVoice: KokoroVoice?,
        blendRatio: Float,
        tokenCount: Int
    ): FloatArray {
        val primaryTable = loadVoiceEmbedding(tier, primaryVoice)
        val primaryVec = sliceStyleVectorForLength(primaryTable, tokenCount)

        if (secondaryVoice == null || secondaryVoice == primaryVoice || blendRatio <= 0.01f) {
            return primaryVec
        }

        val alpha = blendRatio.coerceIn(0f, 1f)
        val secondaryTable = loadVoiceEmbedding(tier, secondaryVoice)
        val secondaryVec = sliceStyleVectorForLength(secondaryTable, tokenCount)

        return FloatArray(STYLE_DIM) { i ->
            (1f - alpha) * primaryVec[i] + alpha * secondaryVec[i]
        }
    }

    private fun sliceStyleVectorForLength(table: FloatArray, tokenCount: Int): FloatArray {
        if (table.size < STYLE_DIM) return FloatArray(STYLE_DIM)
        val numVectors = table.size / STYLE_DIM
        val styleIdx = tokenCount.coerceIn(0, numVectors - 1)
        val offset = styleIdx * STYLE_DIM
        return table.copyOfRange(offset, offset + STYLE_DIM)
    }

    fun deleteTierModel(tier: TtsEngineTier) {
        getModelFile(tier)?.let {
            if (it.exists()) it.delete()
            File(it.parentFile, "${it.name}.part").delete()
            File(it.parentFile, "${it.name}.part.etag").delete()
        }
        refreshStatus(tier)
    }

    private fun downloadFileWithProgress(
        url: String,
        destination: File,
        cancellationSignal: AtomicBoolean? = null,
        onProgress: (Float) -> Unit
    ) {
        destination.parentFile?.mkdirs()
        val tempFile = File(destination.parentFile, "${destination.name}.part")
        val validatorFile = File(destination.parentFile, "${destination.name}.part.etag")
        var existingBytes = tempFile.takeIf { it.isFile }?.length() ?: 0L
        var savedValidator = validatorFile.takeIf { it.isFile }
            ?.readText()
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        // Never append old bytes when the server did not give us a validator for that partial file.
        if (existingBytes > 0L && savedValidator == null) {
            check(tempFile.delete()) { "Could not reset the incomplete ${destination.name} download." }
            existingBytes = 0L
        }

        repeat(MAX_RANGE_REQUESTS) {
            ensureDownloadNotCancelled(cancellationSignal)
            val requestBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "Renai-Android/0.8.1.0")
            if (existingBytes > 0L) {
                requestBuilder.header("Range", "bytes=$existingBytes-")
                savedValidator?.let { requestBuilder.header("If-Range", it) }
            }

            val call = httpClient.newCall(requestBuilder.build())
            if (cancellationSignal != null) {
                activeDownloadCall = call
                if (cancellationSignal.get()) call.cancel()
            }
            try {
                call.execute().use { response ->
                if (response.code == 416) {
                    val total = TtsDownloadTransferPolicy.totalForUnsatisfiedRange(response.header("Content-Range"))
                    if (total != null && tempFile.length() == total && promoteCompletedFile(tempFile, validatorFile, destination)) {
                        onProgress(1f)
                        return
                    }
                    tempFile.delete()
                    validatorFile.delete()
                    throw IllegalStateException("The incomplete ${destination.name} download could not be resumed.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} downloading ${destination.name}")
                }

                val body = response.body
                    ?: throw IllegalStateException("Empty response body for ${destination.name}")
                val plan = TtsDownloadTransferPolicy.resolve(
                    responseCode = response.code,
                    existingBytes = existingBytes,
                    contentRange = response.header("Content-Range"),
                    contentLength = body.contentLength()
                ) ?: run {
                    tempFile.delete()
                    validatorFile.delete()
                    throw IllegalStateException("The server returned an invalid byte range for ${destination.name}.")
                }

                val responseValidator = response.header("ETag")?.trim()?.takeIf(String::isNotEmpty)
                if (plan.append && savedValidator != null && responseValidator != null && responseValidator != savedValidator) {
                    tempFile.delete()
                    validatorFile.delete()
                    throw IllegalStateException("The ${destination.name} file changed during its download. Retry it.")
                }
                if (plan.append && tempFile.length() != plan.expectedStart) {
                    throw IllegalStateException("The partial ${destination.name} file changed during its download.")
                }
                if (!plan.append && tempFile.exists() && !tempFile.delete()) {
                    throw IllegalStateException("Could not restart the ${destination.name} download.")
                }
                if (responseValidator != null) {
                    validatorFile.writeText(responseValidator)
                    savedValidator = responseValidator
                } else if (!plan.append) {
                    validatorFile.delete()
                    savedValidator = null
                }

                var responseBytes = 0L
                body.byteStream().use { input ->
                    FileOutputStream(tempFile, plan.append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            responseBytes += read
                            val downloadedBytes = plan.expectedStart + responseBytes
                            plan.expectedTotalBytes?.takeIf { it > 0L }?.let { total ->
                                onProgress((downloadedBytes.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                        output.fd.sync()
                    }
                }

                if (plan.expectedResponseBytes != null && responseBytes != plan.expectedResponseBytes) {
                    throw IllegalStateException("The ${destination.name} download ended before its byte range was complete.")
                }
                val completedBytes = tempFile.length()
                val expectedTotal = plan.expectedTotalBytes
                if (expectedTotal == null) {
                    throw IllegalStateException("The server did not report a complete size for ${destination.name}.")
                }
                if (completedBytes > expectedTotal) {
                    tempFile.delete()
                    validatorFile.delete()
                    throw IllegalStateException("The ${destination.name} download exceeded its expected size.")
                }
                if (completedBytes < expectedTotal) {
                    check(completedBytes > existingBytes) {
                        "The server made no progress downloading ${destination.name}."
                    }
                    existingBytes = completedBytes
                    savedValidator = responseValidator ?: savedValidator
                    return@use
                }
                if (!promoteCompletedFile(tempFile, validatorFile, destination)) {
                    throw IllegalStateException("Could not activate the downloaded ${destination.name} file.")
                }
                onProgress(1f)
                return
                }
            } finally {
                if (cancellationSignal != null && activeDownloadCall === call) activeDownloadCall = null
            }
        }
        throw IllegalStateException("The server returned too many partial ranges for ${destination.name}.")
    }

    private fun ensureDownloadNotCancelled(cancellationSignal: AtomicBoolean?) {
        if (cancellationSignal?.get() == true) {
            throw CancellationException("Neural voice download cancelled.")
        }
    }

    private fun promoteCompletedFile(tempFile: File, validatorFile: File, destination: File): Boolean {
        return try {
            try {
                Files.move(
                    tempFile.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            validatorFile.delete()
            true
        } catch (_: Exception) {
            false
        }
    }

}
