package com.birkneo.Renai.ai.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import kotlin.math.abs

/**
 * Hardware-optimized ONNX Runtime synthesizer for **Kokoro-82M v1.0** and **KittenTTS Nano**.
 *
 * Architectural notes for Android `arm64-v8a`:
 * - Uses `OrtEnvironment.createSession(modelFile.absolutePath, options)` so the 92MB INT8 model is
 *   memory-mapped (`mmap`) directly from flash storage without allocating duplicate buffers on the JVM heap.
 * - Uses 4 intra-op CPU threads (`OptLevel.ALL_OPT`) which avoids NNAPI dynamic-shape graph partitioning stalls
 *   on Kokoro's ISTFTNet vocoder.
 * - Auto-detects whether the model expects `input_ids` (`onnx-community`) or `tokens` (`thewh1teagle`)
 *   and whether `speed` is `FLOAT` or `INT32`.
 * - Outputs 24,000 Hz mono float32 PCM samples normalized in `[-1.0f, 1.0f]`.
 */
class KokoroOnnxEngine {

    companion object {
        const val SAMPLE_RATE_HZ = 24_000
    }

    private val sessionMutex = Mutex()
    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var loadedModelPath: String? = null
    private var loadedTier: TtsEngineTier? = null
    private var inputIdsTensorName: String = "input_ids"
    private var speedIsInt32: Boolean = false

    val isReady: Boolean
        get() = ortSession != null && loadedModelPath != null

    /**
     * Lazily initializes or switches the ONNX Runtime session for the given [modelFile].
     */
    suspend fun ensureLoaded(tier: TtsEngineTier, modelFile: File): Boolean = sessionMutex.withLock {
        if (!modelFile.exists() || modelFile.length() < 1_000_000L) return@withLock false
        if (ortSession != null && loadedModelPath == modelFile.absolutePath) return@withLock true

        closeSessionLocked()

        return@withLock try {
            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val session = env.createSession(modelFile.absolutePath, options)
            val inputNames = session.inputNames
            inputIdsTensorName = when {
                "input_ids" in inputNames -> "input_ids"
                "tokens" in inputNames -> "tokens"
                else -> inputNames.firstOrNull() ?: "input_ids"
            }

            val speedNodeInfo = session.inputInfo["speed"]?.info as? TensorInfo
            speedIsInt32 = speedNodeInfo?.type == OnnxJavaType.INT32

            ortSession = session
            loadedModelPath = modelFile.absolutePath
            loadedTier = tier
            true
        } catch (_: Exception) {
            closeSessionLocked()
            false
        }
    }

    /**
     * Synthesizes a single batch of unpadded Kokoro phoneme token IDs (`1..510` tokens) into
     * 24,000 Hz mono float32 PCM audio.
     */
    suspend fun synthesizeBatch(
        unpaddedTokens: IntArray,
        styleVector: FloatArray,
        speed: Float = 1.0f
    ): FloatArray = sessionMutex.withLock {
        val env = ortEnv ?: return@withLock FloatArray(0)
        val session = ortSession ?: return@withLock FloatArray(0)
        if (unpaddedTokens.isEmpty()) return@withLock FloatArray(0)

        val paddedIds = KokoroTokenizer.padTokenIds(unpaddedTokens)
        val style256 = if (styleVector.size == NeuralTtsModelManager.STYLE_DIM) {
            styleVector
        } else {
            FloatArray(NeuralTtsModelManager.STYLE_DIM) { i -> styleVector.getOrElse(i) { 0f } }
        }
        val clampedSpeed = speed.coerceIn(0.5f, 2.0f)

        var inputIdsTensor: OnnxTensor? = null
        var styleTensor: OnnxTensor? = null
        var speedTensor: OnnxTensor? = null

        try {
            inputIdsTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(paddedIds),
                longArrayOf(1L, paddedIds.size.toLong())
            )
            styleTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(style256),
                longArrayOf(1L, NeuralTtsModelManager.STYLE_DIM.toLong())
            )
            speedTensor = if (speedIsInt32) {
                OnnxTensor.createTensor(
                    env,
                    IntBuffer.wrap(intArrayOf(clampedSpeed.toInt().coerceAtLeast(1))),
                    longArrayOf(1L)
                )
            } else {
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(clampedSpeed)),
                    longArrayOf(1L)
                )
            }

            val inputs = mapOf(
                inputIdsTensorName to inputIdsTensor,
                "style" to styleTensor,
                "speed" to speedTensor
            )

            session.run(inputs).use { results ->
                if (results.size() == 0) return@withLock FloatArray(0)
                val outValue = results[0] as? OnnxTensor ?: return@withLock FloatArray(0)
                val floatBuf = outValue.floatBuffer
                val rawAudio = FloatArray(floatBuf.remaining())
                floatBuf.get(rawAudio)
                return@withLock postProcessAudio(rawAudio, loadedTier)
            }
        } catch (_: Exception) {
            return@withLock FloatArray(0)
        } finally {
            runCatching { inputIdsTensor?.close() }
            runCatching { styleTensor?.close() }
            runCatching { speedTensor?.close() }
        }
    }

    /**
     * Trims leading/trailing synthesis click or dead-air silence while preserving a smooth 20ms decay tail,
     * and applies a 5ms micro-fade at boundaries to eliminate inter-clause clicks.
     */
    private fun postProcessAudio(raw: FloatArray, tier: TtsEngineTier?): FloatArray {
        if (raw.isEmpty()) return raw

        var startIdx = 0
        var endIdx = raw.lastIndex

        // KittenTTS Nano occasionally emits a short click in the first ~1500 samples
        if (tier == TtsEngineTier.KITTEN_NANO_INT8 && raw.size > 4500) {
            startIdx = 1200
        } else {
            while (startIdx < raw.size - 1 && abs(raw[startIdx]) < 0.004f) {
                startIdx++
            }
            startIdx = (startIdx - 120).coerceAtLeast(0)
        }

        // Trim trailing dead air (< 0.008f), keeping ~480 samples (20ms at 24kHz) for natural decay
        while (endIdx > startIdx && abs(raw[endIdx]) < 0.008f) {
            endIdx--
        }
        endIdx = (endIdx + 480).coerceAtMost(raw.lastIndex)

        if (endIdx <= startIdx) return FloatArray(0)
        val trimmed = raw.copyOfRange(startIdx, endIdx + 1)

        // Apply 120-sample (5ms) linear fade-in/fade-out to prevent pop/click between streamed clauses
        val fadeSamples = minOf(120, trimmed.size / 4)
        for (i in 0 until fadeSamples) {
            val gain = i.toFloat() / fadeSamples.toFloat()
            trimmed[i] = (trimmed[i] * gain).coerceIn(-1f, 1f)
            val tailIdx = trimmed.lastIndex - i
            trimmed[tailIdx] = (trimmed[tailIdx] * gain).coerceIn(-1f, 1f)
        }

        return trimmed
    }

    suspend fun release() = sessionMutex.withLock {
        closeSessionLocked()
    }

    /** Excludes model load and inference while closing the active session and mutating its model files. */
    suspend fun releaseAndRun(block: () -> Unit) = sessionMutex.withLock {
        closeSessionLocked()
        block()
    }

    private fun closeSessionLocked() {
        runCatching { ortSession?.close() }
        ortSession = null
        loadedModelPath = null
        loadedTier = null
    }
}
