package com.birkneo.Renai.ai.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Frame-level speech probability source. Each call consumes exactly [FRAME_SAMPLES]
 * 16 kHz mono float samples (32 ms) and returns P(speech) in [0, 1].
 */
interface SpeechProbabilityModel : AutoCloseable {
    val isNeural: Boolean
    fun reset()
    fun speechProbability(frame: FloatArray): Float

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 512 // 32 ms @ 16 kHz (required by Silero v5)
    }
}

/**
 * Silero VAD v5 (MIT, ~2 MB) running on ONNX Runtime. Robust to background noise, music,
 * keyboard clicks and TV chatter — the failure modes of the old fixed-threshold energy VAD.
 * ~0.3–0.6 ms per 32 ms frame on a modern arm64 CPU.
 */
class SileroVadModel private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession
) : SpeechProbabilityModel {

    override val isNeural = true

    private val contextSize = 64
    private var state = FloatArray(2 * 1 * 128)
    private var context = FloatArray(contextSize)
    private val inputBuffer = FloatArray(contextSize + SpeechProbabilityModel.FRAME_SAMPLES)
    private val srTensor = OnnxTensor.createTensor(
        env, LongBuffer.wrap(longArrayOf(SpeechProbabilityModel.SAMPLE_RATE.toLong())), longArrayOf()
    )

    override fun reset() {
        state = FloatArray(2 * 1 * 128)
        context = FloatArray(contextSize)
    }

    override fun speechProbability(frame: FloatArray): Float {
        System.arraycopy(context, 0, inputBuffer, 0, contextSize)
        System.arraycopy(frame, 0, inputBuffer, contextSize, SpeechProbabilityModel.FRAME_SAMPLES)

        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputBuffer), longArrayOf(1, inputBuffer.size.toLong())).use { input ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).use { stateIn ->
                session.run(mapOf("input" to input, "state" to stateIn, "sr" to srTensor)).use { out ->
                    @Suppress("UNCHECKED_CAST")
                    val prob = (out[0].value as Array<FloatArray>)[0][0]
                    @Suppress("UNCHECKED_CAST")
                    val newState = out[1].value as Array<Array<FloatArray>>
                    var k = 0
                    for (a in newState) for (b in a) for (v in b) state[k++] = v
                    System.arraycopy(frame, SpeechProbabilityModel.FRAME_SAMPLES - contextSize, context, 0, contextSize)
                    return prob
                }
            }
        }
    }

    override fun close() {
        runCatching { srTensor.close() }
        runCatching { session.close() }
    }

    companion object {
        private const val ASSET_PATH = "vad/silero_vad.onnx"

        fun tryCreate(context: Context): SileroVadModel? = try {
            val env = OrtEnvironment.getEnvironment()
            val bytes = context.assets.open(ASSET_PATH).use { it.readBytes() }
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            SileroVadModel(env, env.createSession(bytes, opts))
        } catch (e: Throwable) {
            Log.w("SileroVad", "Neural VAD unavailable, using adaptive energy VAD: ${e.message}")
            null
        }
    }
}

/**
 * Fallback detector: adaptive noise-floor energy VAD. Instead of a fixed threshold it tracks the
 * ambient noise floor (slow EMA during non-speech) and maps SNR above that floor to a pseudo
 * probability, so it works in both quiet rooms and noisy cars.
 */
class AdaptiveEnergyVad : SpeechProbabilityModel {
    override val isNeural = false
    private var noiseFloorDb = -55f

    override fun reset() { noiseFloorDb = -55f }

    override fun speechProbability(frame: FloatArray): Float {
        val db = frameDbfs(frame)
        val snr = db - noiseFloorDb
        // Track floor quickly downward, slowly upward (only when clearly not speech).
        noiseFloorDb = when {
            db < noiseFloorDb -> 0.7f * noiseFloorDb + 0.3f * db
            snr < 6f -> 0.98f * noiseFloorDb + 0.02f * db
            else -> noiseFloorDb
        }.coerceIn(-90f, -20f)
        return ((snr - 6f) / 12f).coerceIn(0f, 1f)
    }

    override fun close() {}
}

fun frameDbfs(frame: FloatArray): Float {
    var sum = 0.0
    for (s in frame) sum += s * s
    val rms = sqrt(sum / frame.size).toFloat()
    return 20f * log10(max(rms, 1e-5f))
}

/**
 * Hysteresis turn detector. Pure logic (no Android deps) so it is fully unit-testable.
 *
 * - Onset: P ≥ [startThreshold] for [onsetFrames] consecutive frames (~96 ms) — rejects clicks/coughs.
 * - Hold: while speaking, frames with P ≥ [endThreshold] reset the hangover timer (two thresholds
 *   prevent flapping on soft syllables).
 * - End of turn: P < [endThreshold] for [hangoverMs] — long enough to tolerate natural
 *   mid-sentence pauses, short enough to feel snappy.
 * - Utterances shorter than [minSpeechMs] are discarded as noise.
 */
class VadTurnDetector(
    private val startThreshold: Float = 0.55f,
    private val endThreshold: Float = 0.35f,
    private val onsetFrames: Int = 3,
    private val hangoverMs: Int = 750,
    private val minSpeechMs: Int = 300,
    private val maxUtteranceMs: Int = 30_000,
    private val frameMs: Int = 32
) {
    enum class Event { NONE, SPEECH_START, SPEECH_END, DISCARDED }

    var inSpeech = false
        private set
    private var onsetRun = 0
    private var silenceMs = 0
    var speechMs = 0
        private set

    fun reset() {
        inSpeech = false; onsetRun = 0; silenceMs = 0; speechMs = 0
    }

    fun process(prob: Float): Event {
        if (!inSpeech) {
            onsetRun = if (prob >= startThreshold) onsetRun + 1 else 0
            if (onsetRun >= onsetFrames) {
                inSpeech = true
                speechMs = onsetRun * frameMs
                silenceMs = 0
                onsetRun = 0
                return Event.SPEECH_START
            }
            return Event.NONE
        }

        speechMs += frameMs
        if (prob >= endThreshold) silenceMs = 0 else silenceMs += frameMs

        val timedOut = speechMs >= maxUtteranceMs
        if (silenceMs >= hangoverMs || timedOut) {
            val voicedMs = speechMs - silenceMs
            inSpeech = false
            silenceMs = 0
            val ev = if (voicedMs >= minSpeechMs) Event.SPEECH_END else Event.DISCARDED
            speechMs = 0
            return ev
        }
        return Event.NONE
    }
}
