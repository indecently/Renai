package com.birkneo.Renai.ai.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.birkneo.Renai.util.AudioRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.Locale

internal enum class AudioReadResult { DATA, RETRY, FAILURE }

/**
 * Conversational Voice Mode speech capture: neural VAD-driven turn detection + streaming STT.
 *
 * Why this replaced the previous design: the old engine let `SpeechRecognizer` own the
 * microphone and guessed end-of-turn from "partial transcript unchanged for 1.15 s". That was
 * unreliable — partials arrive in bursts (premature cut-offs), the recognizer times out with
 * NO_MATCH during silence (constant restart churn + beeps), and the fallback used a fixed
 * energy threshold that broke in any non-quiet room.
 *
 * New pipeline (one mic, one source of truth):
 * ```
 * AudioRecord (16 kHz, VOICE_RECOGNITION, AEC) ── 32 ms frames ──► Silero VAD v5 (ONNX)
 *        │                                                               │
 *        │                                              VadTurnDetector (hysteresis)
 *        ▼                                                               │
 *   300 ms pre-roll ring ──(on speech onset)──► pipe ──► SpeechRecognizer (EXTRA_AUDIO_SOURCE,
 *                                                         on-device only) → partials/final
 *   PCM accumulator ─────────(if on-device STT unavailable/empty)──► WAV → Gemma local audio input
 * ```
 * - The **VAD alone** decides when the user starts and finishes speaking. The recognizer only
 *   transcribes, so it never runs (or times out) during silence.
 * - The 300 ms pre-roll means the first syllable is never clipped.
 * - The mic stays open across the whole listening phase, so there are no restart gaps.
 */
class VoiceSttEngine(
    context: Context,
    @Suppress("unused") private val audioRecorder: AudioRecorder
) {
    private val appContext = context.applicationContext
    private val main = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _micAmplitude = MutableStateFlow(0f)
    val micAmplitude: StateFlow<Float> = _micAmplitude.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    /** True while the VAD believes the user is currently talking (for UI). */
    private val _isUserSpeaking = MutableStateFlow(false)
    val isUserSpeaking: StateFlow<Boolean> = _isUserSpeaking.asStateFlow()

    // ---- VAD ----
    private val vadModel: SpeechProbabilityModel by lazy {
        SileroVadModel.tryCreate(appContext) ?: AdaptiveEnergyVad()
    }
    private val detector = VadTurnDetector()

    // ---- Mic thread state ----
    @Volatile private var micThread: Thread? = null
    @Volatile private var activeAudioRecord: AudioRecord? = null
    @Volatile private var micRunning = false
    @Volatile private var forceEndRequested = false
    @Volatile private var pipeOut: OutputStream? = null
    private val preRoll = ArrayDeque<ShortArray>()
    private val utterancePcm = ByteArrayOutputStream()

    // ---- Recognizer state (main thread only) ----
    private var recognizer: SpeechRecognizer? = null
    private var recognizerIsOnDevice = false
    private var onDeviceFailedForTurn = false
    private var recognizerUnavailable = false
    private var pipeRead: ParcelFileDescriptor? = null
    private var recognizerActive = false
    private val finalizedSegments = mutableListOf<String>()
    private var livePartial = ""
    private var awaitingFinal = false
    private var finalizeTimeoutJob: Job? = null

    // ---- Turn callbacks ----
    private var onUtteranceCommitted: ((text: String, audioUri: String?) -> Unit)? = null
    private var onMicrophoneError: ((String) -> Unit)? = null
    private var committedInCurrentCycle = false

    /**
     * Starts listening for a single user turn. [onCommitted] fires once with the transcript (or a
     * WAV uri for Gemma's audio encoder if transcription is unavailable). The mic stays open until
     * a real utterance is captured, so [onSilenceTimeoutRetry] is no longer needed (kept for API
     * compatibility).
     */
    fun startListening(
        onCommitted: (text: String, audioUri: String?) -> Unit,
        @Suppress("UNUSED_PARAMETER") onSilenceTimeoutRetry: () -> Unit = {},
        onMicrophoneError: (String) -> Unit = {}
    ) {
        main.launch {
            val previousMicThread = stopListeningInternal()
            if (previousMicThread != null && previousMicThread !== Thread.currentThread()) {
                withContext(Dispatchers.IO) {
                    runCatching { previousMicThread.join(MIC_LOOP_SHUTDOWN_TIMEOUT_MS) }
                }
            }
            if (previousMicThread?.isAlive == true) {
                resetTurnState()
                onMicrophoneError(MICROPHONE_FAILURE_MESSAGE)
                return@launch
            }
            onUtteranceCommitted = onCommitted
            this@VoiceSttEngine.onMicrophoneError = onMicrophoneError
            committedInCurrentCycle = false
            onDeviceFailedForTurn = false
            resetTurnState()
            _isListening.value = true
            startMicLoop()
        }
    }

    /** Manual "send now": ends the current utterance immediately. */
    fun forceCommitCurrentSpeech(): Boolean {
        if (!_isListening.value || committedInCurrentCycle) return false
        if (detector.inSpeech) {
            forceEndRequested = true
            return true
        }
        val text = currentTranscript()
        if (text.isNotBlank()) {
            commitTurn(text, null)
            return true
        }
        return false
    }

    fun stopListening() {
        main.launch { stopListeningInternal() }
    }

    fun release() {
        main.launch {
            stopListeningInternal()
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { vadModel.close() }
        }
    }

    // =====================================================================================
    // Mic + VAD loop (dedicated high-priority audio thread)
    // =====================================================================================

    @SuppressLint("MissingPermission")
    private fun startMicLoop() {
        if (micRunning) return
        micRunning = true
        forceEndRequested = false
        val thread = Thread({ runMicLoop() }, "Renai-VoiceVAD")
        micThread = thread
        thread.start()
    }

    @SuppressLint("MissingPermission")
    private fun runMicLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val frameSamples = SpeechProbabilityModel.FRAME_SAMPLES
        val minBuf = AudioRecord.getMinBufferSize(
            SpeechProbabilityModel.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SpeechProbabilityModel.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, frameSamples * 2 * 8)
            )
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord init failed", e)
            reportMicrophoneFailure()
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            reportMicrophoneFailure()
            return
        }
        activeAudioRecord = record
        // A stop can race with AudioRecord construction. Do not start hardware capture
        // after the caller has already invalidated this listening cycle.
        if (!micRunning) {
            activeAudioRecord = null
            record.release()
            return
        }
        val aec = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null

        vadModel.reset()
        detector.reset()
        val shorts = ShortArray(frameSamples)
        val floats = FloatArray(frameSamples)
        var smoothedAmp = 0f

        try {
            record.startRecording()
            while (micRunning) {
                var read = 0
                while (read < frameSamples && micRunning) {
                    val n = record.read(shorts, read, frameSamples - read)
                    when (classifyAudioReadResult(n)) {
                        AudioReadResult.DATA -> read += n
                        AudioReadResult.RETRY -> Thread.sleep(2L)
                        AudioReadResult.FAILURE -> {
                            Log.e(TAG, "AudioRecord.read failed with code=$n")
                            reportMicrophoneFailure()
                            break
                        }
                    }
                }
                if (!micRunning || read < frameSamples) continue

                for (i in 0 until frameSamples) floats[i] = shorts[i] / 32768f

                // UI amplitude (-60..-10 dBFS → 0..1, attack fast / release slow)
                val target = ((frameDbfs(floats) + 60f) / 50f).coerceIn(0f, 1f)
                smoothedAmp = if (target > smoothedAmp) 0.6f * target + 0.4f * smoothedAmp else 0.85f * smoothedAmp + 0.15f * target
                _micAmplitude.value = smoothedAmp.coerceAtLeast(0.02f)

                val prob = runCatching { vadModel.speechProbability(floats) }.getOrDefault(0f)
                var event = detector.process(prob)
                if (forceEndRequested && detector.inSpeech) {
                    forceEndRequested = false
                    detector.reset()
                    event = VadTurnDetector.Event.SPEECH_END
                }

                val frameCopy = shorts.copyOf()
                when (event) {
                    VadTurnDetector.Event.SPEECH_START -> {
                        synchronized(utterancePcm) {
                            utterancePcm.reset()
                            preRoll.forEach { utterancePcm.write(it.toLeBytes()) }
                            utterancePcm.write(frameCopy.toLeBytes())
                        }
                        val pre = preRoll.toList() + listOf(frameCopy)
                        preRoll.clear()
                        main.launch { onSpeechStart(pre) }
                    }
                    VadTurnDetector.Event.NONE -> {
                        if (detector.inSpeech) {
                            synchronized(utterancePcm) { utterancePcm.write(frameCopy.toLeBytes()) }
                            writeToPipe(frameCopy)
                        } else {
                            preRoll.addLast(frameCopy)
                            while (preRoll.size > PRE_ROLL_FRAMES && preRoll.isNotEmpty()) preRoll.pollFirst()
                        }
                    }
                    VadTurnDetector.Event.SPEECH_END -> {
                        writeToPipe(frameCopy)
                        main.launch { onSpeechEnd() }
                    }
                    VadTurnDetector.Event.DISCARDED -> {
                        main.launch { onSpeechDiscarded() }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Mic loop error", e)
            reportMicrophoneFailure()
        } finally {
            runCatching { record.stop() }
            runCatching { aec?.release() }
            record.release()
            if (activeAudioRecord === record) activeAudioRecord = null
            _micAmplitude.value = 0f
        }
    }

    private fun reportMicrophoneFailure() {
        if (!micRunning) return
        micRunning = false
        main.launch {
            if (!_isListening.value || committedInCurrentCycle) return@launch
            finalizeTimeoutJob?.cancel()
            closePipeWriter()
            if (recognizerActive) runCatching { recognizer?.cancel() }
            recognizerActive = false
            _isListening.value = false
            _isUserSpeaking.value = false
            _micAmplitude.value = 0f
            resetTurnState()
            onMicrophoneError?.invoke(MICROPHONE_FAILURE_MESSAGE)
        }
    }

    private fun writeToPipe(frame: ShortArray) {
        val out = pipeOut ?: return
        try {
            out.write(frame.toLeBytes())
        } catch (_: IOException) {
            pipeOut = null
        }
    }

    // =====================================================================================
    // Turn events (main thread)
    // =====================================================================================

    private fun onSpeechStart(preRollFrames: List<ShortArray>) {
        if (committedInCurrentCycle || !_isListening.value) return
        _isUserSpeaking.value = true
        awaitingFinal = false
        finalizeTimeoutJob?.cancel()
        if (finalizedSegments.isEmpty() && livePartial.isEmpty()) _partialTranscript.value = ""
        startRecognizerSession(preRollFrames)
    }

    private fun onSpeechEnd() {
        if (committedInCurrentCycle) return
        _isUserSpeaking.value = false
        awaitingFinal = true
        closePipeWriter() // EOF → recognizer finalizes immediately
        if (!recognizerActive) {
            finalizeTurn()
            return
        }
        finalizeTimeoutJob?.cancel()
        finalizeTimeoutJob = main.launch {
            delay(FINAL_RESULT_TIMEOUT_MS)
            if (awaitingFinal) finalizeTurn()
        }
    }

    private fun onSpeechDiscarded() {
        _isUserSpeaking.value = false
        closePipeWriter()
        if (recognizerActive) runCatching { recognizer?.cancel() }
        recognizerActive = false
        if (finalizedSegments.isEmpty()) {
            livePartial = ""
            _partialTranscript.value = ""
        }
    }

    private fun finalizeTurn() {
        awaitingFinal = false
        finalizeTimeoutJob?.cancel()
        if (committedInCurrentCycle) return
        val text = currentTranscript()
        if (text.isNotBlank()) {
            commitTurn(text, null)
            return
        }
        // No transcript (recognizer unavailable / failed): hand raw audio to Gemma's audio encoder.
        val pcm = synchronized(utterancePcm) { utterancePcm.toByteArray() }
        val voicedMs = pcm.size / 2 * 1000 / SpeechProbabilityModel.SAMPLE_RATE
        if (voicedMs >= 400) {
            val wav = File(appContext.cacheDir, "voice_call_${System.currentTimeMillis()}.wav")
            writeWav(wav, pcm)
            commitTurn(AUDIO_TURN_PROMPT, wav.toURI().toString())
        } else {
            resetTurnState() // keep listening
        }
    }

    private fun commitTurn(text: String, audioUri: String?) {
        if (committedInCurrentCycle) return
        committedInCurrentCycle = true
        val callback = onUtteranceCommitted
        _partialTranscript.value = text.takeUnless { audioUri != null } ?: _partialTranscript.value
        stopListeningInternal()
        callback?.invoke(text, audioUri)
    }

    private fun currentTranscript(): String =
        (finalizedSegments + livePartial).filter { it.isNotBlank() }.joinToString(" ").trim()

    private fun publishTranscript() {
        _partialTranscript.value = currentTranscript()
    }

    private fun resetTurnState() {
        finalizedSegments.clear()
        livePartial = ""
        awaitingFinal = false
        _partialTranscript.value = ""
        _isUserSpeaking.value = false
        synchronized(utterancePcm) { utterancePcm.reset() }
    }

    // =====================================================================================
    // SpeechRecognizer fed from our own PCM stream (EXTRA_AUDIO_SOURCE, API 33+)
    // =====================================================================================

    private fun obtainRecognizer(): SpeechRecognizer? {
        if (recognizerUnavailable) return null
        val onDeviceAvailable = SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        if (!shouldAttemptOnDeviceSpeechRecognition(onDeviceAvailable, onDeviceFailedForTurn)) return null
        recognizer?.let { if (recognizerIsOnDevice) return it else runCatching { it.destroy() } }
        recognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } catch (e: Exception) {
            Log.w(TAG, "Recognizer creation failed", e); null
        }
        recognizerIsOnDevice = recognizer != null
        if (recognizer == null) recognizerUnavailable = true
        recognizer?.setRecognitionListener(listener)
        return recognizer
    }

    private fun startRecognizerSession(preRollFrames: List<ShortArray>) {
        val rec = obtainRecognizer() ?: return
        closePipeWriter()
        val pipe = try { ParcelFileDescriptor.createPipe() } catch (e: IOException) { return }
        pipeRead = pipe[0]
        val writer = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SpeechProbabilityModel.SAMPLE_RATE)
            // Our VAD owns endpointing; keep the recognizer from cutting off mid-pause.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
        }
        try {
            rec.startListening(intent)
            recognizerActive = true
            try {
                preRollFrames.forEach { writer.write(it.toLeBytes()) }
            } catch (_: IOException) {}
            pipeOut = writer
        } catch (e: Exception) {
            Log.w(TAG, "startListening failed", e)
            runCatching { writer.close() }
            recognizerActive = false
        }
    }

    private fun closePipeWriter() {
        val out = pipeOut
        pipeOut = null
        runCatching { out?.close() }
        runCatching { pipeRead?.close() }
        pipeRead = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {} // amplitude comes from our own mic loop
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (committedInCurrentCycle) return
            val latest = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            if (latest.isNotEmpty()) {
                livePartial = latest
                publishTranscript()
            }
        }

        override fun onResults(results: Bundle?) {
            recognizerActive = false
            if (committedInCurrentCycle) return
            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty().ifEmpty { livePartial }
            if (best.isNotBlank()) finalizedSegments += best
            livePartial = ""
            publishTranscript()
            if (awaitingFinal) {
                finalizeTurn()
            } else if (detector.inSpeech) {
                // Recognizer endpointed on its own mid-utterance: chain a new session seamlessly.
                startRecognizerSession(emptyList())
            }
        }

        override fun onError(error: Int) {
            recognizerActive = false
            if (committedInCurrentCycle) return
            Log.w(TAG, "Recognizer error $error (onDevice=$recognizerIsOnDevice)")
            val retryable = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ||
                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                error == SpeechRecognizer.ERROR_CLIENT
            if (recognizerIsOnDevice && retryable) {
                // Fall back to captured PCM and the local model for this turn. A standard
                // recognizer may use a network service despite EXTRA_PREFER_OFFLINE.
                onDeviceFailedForTurn = true
            } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                recognizerUnavailable = true
            }
            if (livePartial.isNotBlank()) {
                finalizedSegments += livePartial
                livePartial = ""
            }
            if (awaitingFinal) {
                finalizeTurn()
            } else if (detector.inSpeech && !recognizerUnavailable && !onDeviceFailedForTurn &&
                error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            ) {
                startRecognizerSession(emptyList())
            }
        }
    }

    // =====================================================================================

    private fun stopListeningInternal(): Thread? {
        micRunning = false
        val stoppingThread = micThread
        runCatching { activeAudioRecord?.stop() }
        finalizeTimeoutJob?.cancel()
        closePipeWriter()
        if (recognizerActive) runCatching { recognizer?.cancel() }
        recognizerActive = false
        awaitingFinal = false
        preRoll.clear()
        _isListening.value = false
        _isUserSpeaking.value = false
        _micAmplitude.value = 0f
        return stoppingThread
    }

    private fun writeWav(file: File, pcm: ByteArray) {
        val sr = SpeechProbabilityModel.SAMPLE_RATE
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(sr); putInt(sr * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.size)
        }.array()
        FileOutputStream(file).use { it.write(header); it.write(pcm) }
    }

    private fun ShortArray.toLeBytes(): ByteArray {
        val out = ByteArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt()
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    companion object {
        private const val TAG = "VoiceSttEngine"
        private const val MIC_LOOP_SHUTDOWN_TIMEOUT_MS = 1_000L
        private const val PRE_ROLL_FRAMES = 10 // 320 ms
        private const val FINAL_RESULT_TIMEOUT_MS = 1_200L
        const val AUDIO_TURN_PROMPT = "Respond naturally in spoken conversation to my voice message."

        internal const val MICROPHONE_FAILURE_MESSAGE =
            "Microphone could not continue. Check its permission, then try again."

        internal fun shouldAttemptOnDeviceSpeechRecognition(available: Boolean, failedForTurn: Boolean): Boolean =
            available && !failedForTurn

        internal fun classifyAudioReadResult(sampleCount: Int): AudioReadResult = when {
            sampleCount > 0 -> AudioReadResult.DATA
            sampleCount == 0 -> AudioReadResult.RETRY
            else -> AudioReadResult.FAILURE
        }
    }
}
