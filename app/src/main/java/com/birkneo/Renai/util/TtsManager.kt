package com.birkneo.Renai.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.birkneo.Renai.ai.tts.KokoroOnnxEngine
import com.birkneo.Renai.ai.tts.KokoroVoice
import com.birkneo.Renai.ai.tts.MisakiG2P
import com.birkneo.Renai.ai.tts.NeuralTtsModelManager
import com.birkneo.Renai.ai.tts.NeuralTtsModelStatus
import com.birkneo.Renai.ai.tts.TtsEngineTier
import com.birkneo.Renai.settings.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.sqrt

/**
 * Hybrid On-Device Neural Text-To-Speech Manager powered by **Kokoro-82M** & **KittenTTS Nano**
 * (ONNX Runtime Android `arm64-v8a` + pure-Kotlin `MisakiG2P`) with seamless Android System TTS fallback.
 *
 * Streaming Pipeline:
 * 1. Incoming Markdown text is cleaned and split into low-latency synthesis clauses (`MisakiG2P.splitIntoSynthesisClauses`),
 *    where Clause 0 is capped short (`<= 75` chars) for sub-350ms Time-to-First-Audio (TTFA).
 * 2. A producer coroutine phonemizes and synthesizes each clause via `KokoroOnnxEngine` into a buffered
 *    `Channel<FloatArray>(capacity = 3)`.
 * 3. A consumer coroutine writes 24,000 Hz mono float32 PCM chunks into an `AudioTrack` (`MODE_STREAM`),
 *    computing live RMS amplitude for UI/mascot reactivity.
 * 4. If the selected neural tier hasn't been downloaded yet (or if `SYSTEM_FALLBACK` is chosen),
 *    transparently falls back to Android's `TextToSpeech` engine so voice playback always works out of the box.
 */
class TtsManager(
    context: Context,
    private val settingsManager: SettingsManager = SettingsManager(context.applicationContext)
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val modelManager = NeuralTtsModelManager(appContext)
    val misakiG2P = MisakiG2P()
    private val onnxEngine = KokoroOnnxEngine()

    private var systemTts: TextToSpeech? = null
    private var isSystemTtsInitialized = false
    private var activeSpeechJob: Job? = null
    private var systemAmplitudeSimJob: Job? = null
    private var systemAmplitudeGeneration: Long? = null
    @Volatile
    private var streamingClauseChannel: Channel<String>? = null
    private val playbackGate = SpeechPlaybackGate()
    @Volatile
    private var activeSystemUtterancePrefix: String? = null
    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    private val streamingCompletion = OneShotCompletion()
    @Volatile
    private var activeSystemTtsTurn: ActiveSystemTtsTurn? = null
    private val streamingPlaybackCompletionGate = StreamingPlaybackCompletionGate()

    private data class ActiveSystemTtsTurn(
        val utterancePrefix: String,
        val completionGeneration: Long,
        val playbackGeneration: Long
    )

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _speechAmplitude = MutableStateFlow(0f)
    val speechAmplitude: StateFlow<Float> = _speechAmplitude.asStateFlow()

    private val _activeEngineLabel = MutableStateFlow("Kokoro-82M Neural")
    val activeEngineLabel: StateFlow<String> = _activeEngineLabel.asStateFlow()

    val modelStatus: StateFlow<NeuralTtsModelStatus> = modelManager.status

    init {
        systemTts = TextToSpeech(appContext, this)
        scope.launch {
            val tierId = settingsManager.ttsEngineTier.first()
            val tier = TtsEngineTier.fromId(tierId)
            modelManager.refreshStatus(tier)
            updateEngineLabel(tier)
            // Preload Misaki 170k lexicon in the background if already downloaded
            val lexFile = modelManager.getLexiconFile()
            if (lexFile.exists()) {
                misakiG2P.loadExternalLexiconIfPresent(lexFile)
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = systemTts?.setLanguage(Locale.getDefault())
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                isSystemTtsInitialized = true
                systemTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val generation = currentSystemUtteranceGeneration(utteranceId) ?: return
                        if (playbackGate.publishIfCurrent(generation) { _isSpeaking.value = true }) {
                            startSystemTtsAmplitudeSimulation(generation)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId?.endsWith("_last") == true) {
                            finishSystemTtsPlayback(utteranceId)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        finishSystemTtsPlayback(utteranceId, stopQueuedSpeech = true)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        finishSystemTtsPlayback(utteranceId, stopQueuedSpeech = true)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        finishSystemTtsPlayback(utteranceId, stopQueuedSpeech = interrupted)
                    }
                })
            }
        }
    }

    private fun startSystemTtsAmplitudeSimulation(generation: Long) {
        if (systemAmplitudeGeneration == generation && systemAmplitudeSimJob?.isActive == true) return
        stopSystemTtsAmplitudeSimulation()
        systemAmplitudeGeneration = generation
        systemAmplitudeSimJob = scope.launch {
            var phase = 0.0
            while (playbackGate.isCurrent(generation) && _isSpeaking.value && kotlinx.coroutines.currentCoroutineContext().isActive) {
                // Organic multi-sine speech envelope for the 60 FPS Voice Call Orb when using System TTS
                val env = (0.38 + 0.28 * kotlin.math.sin(phase) + 0.18 * kotlin.math.sin(phase * 2.3 + 0.7)).toFloat()
                publishIfCurrent(generation) { _speechAmplitude.value = env.coerceIn(0.08f, 0.92f) }
                phase += 0.42
                kotlinx.coroutines.delay(45L)
            }
            publishIfCurrent(generation) { _speechAmplitude.value = 0f }
        }
    }

    private fun stopSystemTtsAmplitudeSimulation() {
        systemAmplitudeSimJob?.cancel()
        systemAmplitudeSimJob = null
        systemAmplitudeGeneration = null
    }

    private fun currentSystemUtteranceGeneration(utteranceId: String?): Long? {
        val prefix = activeSystemUtterancePrefix ?: return null
        if (utteranceId == null || !utteranceId.startsWith(prefix)) return null
        val streamingTurn = activeSystemTtsTurn
        if (streamingTurn != null && streamingTurn.utterancePrefix == prefix) {
            return streamingTurn.playbackGeneration.takeIf(playbackGate::isCurrent)
        }
        return prefix.removePrefix("speech_").removeSuffix("_")
            .toLongOrNull()
            ?.takeIf(playbackGate::isCurrent)
    }

    @Synchronized
    private fun finishSystemTtsPlayback(utteranceId: String?, stopQueuedSpeech: Boolean = false) {
        val activeTurn = activeSystemTtsTurn
        val prefix = activeSystemUtterancePrefix ?: return
        val generation = currentSystemUtteranceGeneration(utteranceId) ?: return
        if (activeTurn != null && !belongsToStreamingTtsTurn(utteranceId, activeTurn.utterancePrefix)) return
        playbackGate.publishIfCurrent(generation) {
            stopSystemTtsAmplitudeSimulation()
            _isSpeaking.value = false
            _speechAmplitude.value = 0f
            if (activeTurn == null) {
                if (stopQueuedSpeech || utteranceId?.endsWith("_last") == true) {
                    activeSystemUtterancePrefix = null
                }
                if (stopQueuedSpeech) systemTts?.stop()
                return@publishIfCurrent
            }
            activeSystemTtsTurn = null
            activeSystemUtterancePrefix = null
            streamingPlaybackCompletionGate.complete(generation)
            val callback = streamingCompletion.take(activeTurn.completionGeneration)
            if (callback != null) {
                if (stopQueuedSpeech) systemTts?.stop()
                callback.invoke()
            }
        }
    }

    /**
     * Speaks [text] using the configured Neural TTS model (`Kokoro-82M` or `KittenTTS Nano`),
     * or falls back to Android's `TextToSpeech` if the neural model is not yet downloaded.
     */
    @Synchronized
    fun speak(text: String) {
        if (text.isBlank()) return
        stop()
        val playbackGeneration = playbackGate.begin()

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val tier = TtsEngineTier.fromId(settingsManager.ttsEngineTier.first())
                val primaryVoice = KokoroVoice.fromId(settingsManager.ttsPrimaryVoice.first())
                val secondaryVoiceId = settingsManager.ttsSecondaryVoice.first()
                val secondaryVoice = secondaryVoiceId?.let { KokoroVoice.fromId(it) }
                val blendRatio = settingsManager.ttsVoiceBlend.first()
                val speed = settingsManager.ttsSpeed.first().coerceIn(0.5f, 2.0f)

                modelManager.refreshStatus(tier)
                if (!playbackGate.isCurrent(playbackGeneration)) return@launch

                val modelFile = modelManager.getModelFile(tier)
                val canUseNeural = tier != TtsEngineTier.SYSTEM_FALLBACK &&
                    modelFile != null &&
                    modelManager.isTierDownloaded(tier)

                if (canUseNeural) {
                    val neuralModelFile = requireNotNull(modelFile)
                    publishIfCurrent(playbackGeneration) {
                        _activeEngineLabel.value = "${tier.displayName} • ${primaryVoice.displayName}"
                    }
                    val spokeNaturally = speakWithNeuralEngine(
                        rawText = text,
                        tier = tier,
                        modelFile = neuralModelFile,
                        primaryVoice = primaryVoice,
                        secondaryVoice = secondaryVoice,
                        blendRatio = blendRatio,
                        speed = speed,
                        playbackGeneration = playbackGeneration
                    )
                    if (spokeNaturally) return@launch
                }

                publishIfCurrent(playbackGeneration) { _activeEngineLabel.value = "System TTS" }
                speakWithSystemTts(text, speed, playbackGeneration)
            } finally {
                publishIfCurrent(playbackGeneration) {
                    _isSynthesizing.value = false
                    if (activeSystemUtterancePrefix == null) {
                        _isSpeaking.value = false
                        _speechAmplitude.value = 0f
                    }
                }
            }
        }
        activeSpeechJob = job
        job.start()
    }

    private suspend fun speakWithNeuralEngine(
        rawText: String,
        tier: TtsEngineTier,
        modelFile: java.io.File,
        primaryVoice: KokoroVoice,
        secondaryVoice: KokoroVoice?,
        blendRatio: Float,
        speed: Float,
        playbackGeneration: Long
    ): Boolean {
        publishIfCurrent(playbackGeneration) {
            _isSynthesizing.value = true
            _isSpeaking.value = true
        }

        try {
            val loaded = onnxEngine.ensureLoaded(tier, modelFile)
            if (!loaded) {
                publishIfCurrent(playbackGeneration) { _isSynthesizing.value = false }
                return false
            }

            misakiG2P.loadExternalLexiconIfPresent(modelManager.getLexiconFile())

            val maxTokensPerBatch = if (tier == TtsEngineTier.KITTEN_NANO_INT8) 260 else 150
            val tokenBatches = misakiG2P.textToTokenBatches(rawText, maxTokensPerBatch = maxTokensPerBatch)
            if (tokenBatches.isEmpty()) {
                publishIfCurrent(playbackGeneration) {
                    _isSynthesizing.value = false
                    _isSpeaking.value = false
                }
                return true
            }

            val pcmChannel = Channel<FloatArray>(capacity = 3)

            // Producer coroutine: synthesizes token batches ahead of playback
            var producerFailure: Throwable? = null
            val producerJob = scope.launch {
                try {
                    for (batch in tokenBatches) {
                        if (!isActive) break
                        val styleVector = modelManager.resolveStyleVector(
                            tier = tier,
                            primaryVoice = primaryVoice,
                            secondaryVoice = secondaryVoice,
                            blendRatio = blendRatio,
                            tokenCount = batch.size
                        )
                        val audioSamples = onnxEngine.synthesizeBatch(
                            unpaddedTokens = batch,
                            styleVector = styleVector,
                            speed = speed
                        )
                        publishIfCurrent(playbackGeneration) { _isSynthesizing.value = false }
                        if (audioSamples.isNotEmpty() && isActive) {
                            pcmChannel.send(audioSamples)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    producerFailure = cancelled
                    throw cancelled
                } catch (error: Exception) {
                    producerFailure = error
                } finally {
                    publishIfCurrent(playbackGeneration) { _isSynthesizing.value = false }
                    pcmChannel.close(producerFailure)
                }
            }

            // Consumer: streams 24,000 Hz float32 PCM to AudioTrack in sub-chunks for smooth RMS telemetry
            var track: AudioTrack? = null
            try {
                val sampleRate = KokoroOnnxEngine.SAMPLE_RATE_HZ
                val minBufBytes = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT
                ).coerceAtLeast(sampleRate * 4 / 5)
                val playbackTrack = createStreamingAudioTrack(sampleRate, minBufBytes)
                track = playbackTrack
                activeAudioTrack = playbackTrack
                playbackTrack.play()

                val frameSliceSize = 1200 // 50ms slices at 24kHz for 20 FPS amplitude telemetry
                for (pcmChunk in pcmChannel) {
                    var offset = 0
                    while (offset < pcmChunk.size && kotlinx.coroutines.currentCoroutineContext().isActive) {
                        val count = minOf(frameSliceSize, pcmChunk.size - offset)
                        // Calculate RMS amplitude for UI reactivity
                        var sumSq = 0f
                        for (i in offset until (offset + count)) {
                            val s = pcmChunk[i]
                            sumSq += s * s
                        }
                        val rms = sqrt(sumSq / count.toFloat()).coerceIn(0f, 1f)
                        publishIfCurrent(playbackGeneration) {
                            _speechAmplitude.value = (rms * 3.2f).coerceIn(0f, 1f)
                        }

                        val written = playbackTrack.write(pcmChunk, offset, count, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) break
                        offset += count
                    }
                }
            } finally {
                producerJob.cancel()
                publishIfCurrent(playbackGeneration) {
                    _speechAmplitude.value = 0f
                    _isSpeaking.value = false
                }
                releaseAudioTrack(track)
            }

            publishIfCurrent(playbackGeneration) { _isSpeaking.value = false }
            return true
        } catch (ce: CancellationException) {
            publishIfCurrent(playbackGeneration) {
                _isSynthesizing.value = false
                _isSpeaking.value = false
                _speechAmplitude.value = 0f
            }
            throw ce
        } catch (_: Exception) {
            publishIfCurrent(playbackGeneration) {
                _isSynthesizing.value = false
                _isSpeaking.value = false
                _speechAmplitude.value = 0f
            }
            return false
        }
    }

    private suspend fun speakWithSystemTts(rawText: String, speed: Float, playbackGeneration: Long) {
        if (!isSystemTtsInitialized) {
            publishIfCurrent(playbackGeneration) { _isSpeaking.value = false }
            return
        }
        val cleanedText = misakiG2P.cleanMarkdownForSpeech(rawText)
        if (cleanedText.isBlank()) {
            publishIfCurrent(playbackGeneration) { _isSpeaking.value = false }
            return
        }

        val chunks = chunkTextForSystemTts(cleanedText)
        val utterancePrefix = "speech_${playbackGeneration}_"
        if (!publishIfCurrent(playbackGeneration) { activeSystemUtterancePrefix = utterancePrefix }) return
        withContext(Dispatchers.Main) {
            publishIfCurrent(playbackGeneration) {
                systemTts?.stop()
                systemTts?.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
                _isSpeaking.value = true
                chunks.forEachIndexed { index, chunk ->
                    val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    val suffix = if (index == chunks.lastIndex) "_last" else ""
                    systemTts?.speak(chunk, queueMode, null, "${utterancePrefix}chunk_${index}$suffix")
                }
            }
        }
    }

    private fun chunkTextForSystemTts(text: String): List<String> {
        val maxChunkSize = 3900
        if (text.length <= maxChunkSize) return listOf(text)

        val chunks = mutableListOf<String>()
        var remainingText = text
        while (remainingText.isNotEmpty()) {
            if (remainingText.length <= maxChunkSize) {
                chunks.add(remainingText)
                break
            }
            var breakPoint = remainingText.lastIndexOf(". ", maxChunkSize)
            if (breakPoint == -1) breakPoint = remainingText.lastIndexOf("? ", maxChunkSize)
            if (breakPoint == -1) breakPoint = remainingText.lastIndexOf("! ", maxChunkSize)
            if (breakPoint == -1) breakPoint = remainingText.lastIndexOf(" ", maxChunkSize)

            if (breakPoint == -1 || breakPoint < maxChunkSize / 2) {
                breakPoint = maxChunkSize
            } else {
                breakPoint += 1
            }
            chunks.add(remainingText.substring(0, breakPoint).trim())
            remainingText = remainingText.substring(breakPoint).trim()
        }
        return chunks
    }

    suspend fun downloadNeuralModel(tier: TtsEngineTier, primaryVoice: KokoroVoice): Result<java.io.File> {
        val res = modelManager.downloadModelBundle(tier, primaryVoice)
        if (res.isSuccess) {
            misakiG2P.loadExternalLexiconIfPresent(modelManager.getLexiconFile())
            updateEngineLabel(tier)
        }
        return res
    }

    suspend fun deleteNeuralModel(tier: TtsEngineTier) {
        stop()
        onnxEngine.releaseAndRun {
            modelManager.deleteTierModel(tier)
        }
    }

    fun updateEngineLabel(tier: TtsEngineTier) {
        _activeEngineLabel.value = when {
            tier == TtsEngineTier.SYSTEM_FALLBACK -> "System TTS"
            modelManager.isTierDownloaded(tier) -> tier.displayName
            else -> "${tier.displayName} (System Fallback until downloaded)"
        }
    }

    /**
     * Begins an incremental clause-streaming TTS turn for Conversational Voice Mode.
     * As `GemmaInference` streams tokens, each completed sentence/clause is pushed via
     * [enqueueStreamingClause] so audio begins playing while the LLM is still generating!
     */
    @Synchronized
    fun startStreamingTurn(
        onComplete: () -> Unit = {},
        onError: (Throwable) -> Unit = {}
    ) {
        stop()
        val playbackGeneration = playbackGate.begin()
        val completionGeneration = streamingCompletion.set(onComplete)
        val turnPrefix = "voice_turn_${completionGeneration}_"
        activeSystemTtsTurn = ActiveSystemTtsTurn(turnPrefix, completionGeneration, playbackGeneration)
        activeSystemUtterancePrefix = turnPrefix
        streamingPlaybackCompletionGate.begin(playbackGeneration)
        val clauseChannel = Channel<String>(capacity = Channel.UNLIMITED)
        streamingClauseChannel = clauseChannel

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            if (!playbackGate.isCurrent(playbackGeneration)) return@launch
            try {
                val tier = TtsEngineTier.fromId(settingsManager.ttsEngineTier.first())
                val primaryVoice = KokoroVoice.fromId(settingsManager.ttsPrimaryVoice.first())
                val secondaryVoiceId = settingsManager.ttsSecondaryVoice.first()
                val secondaryVoice = secondaryVoiceId?.let { KokoroVoice.fromId(it) }
                val blendRatio = settingsManager.ttsVoiceBlend.first()
                val speed = settingsManager.ttsSpeed.first().coerceIn(0.5f, 2.0f)

                val modelFile = modelManager.getModelFile(tier)
                val canUseNeural = tier != TtsEngineTier.SYSTEM_FALLBACK &&
                    modelFile != null &&
                    modelManager.isTierDownloaded(tier) &&
                    onnxEngine.ensureLoaded(tier, modelFile)

                if (canUseNeural) {
                    publishIfCurrent(playbackGeneration) {
                        _activeEngineLabel.value = "${tier.displayName} • ${primaryVoice.displayName}"
                    }
                    misakiG2P.loadExternalLexiconIfPresent(modelManager.getLexiconFile())

                    val pcmChannel = Channel<FloatArray>(capacity = 4)
                    val maxTokensPerBatch = if (tier == TtsEngineTier.KITTEN_NANO_INT8) 240 else 140

                    var producerFailure: Throwable? = null
                    val producerJob = scope.launch {
                        try {
                            for (rawClause in clauseChannel) {
                                if (!kotlinx.coroutines.currentCoroutineContext().isActive) break
                                publishIfCurrent(playbackGeneration) { _isSynthesizing.value = true }
                                val batches = misakiG2P.textToTokenBatches(rawClause, maxTokensPerBatch = maxTokensPerBatch)
                                for (batch in batches) {
                                    if (!kotlinx.coroutines.currentCoroutineContext().isActive) break
                                    val styleVector = modelManager.resolveStyleVector(
                                        tier = tier,
                                        primaryVoice = primaryVoice,
                                        secondaryVoice = secondaryVoice,
                                        blendRatio = blendRatio,
                                        tokenCount = batch.size
                                    )
                                    val samples = onnxEngine.synthesizeBatch(
                                        unpaddedTokens = batch,
                                        styleVector = styleVector,
                                        speed = speed
                                    )
                                    publishIfCurrent(playbackGeneration) { _isSynthesizing.value = false }
                                    if (samples.isNotEmpty() && kotlinx.coroutines.currentCoroutineContext().isActive) {
                                        publishIfCurrent(playbackGeneration) { _isSpeaking.value = true }
                                        pcmChannel.send(samples)
                                    }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            producerFailure = cancelled
                            throw cancelled
                        } catch (error: Exception) {
                            producerFailure = error
                        } finally {
                            publishIfCurrent(playbackGeneration) { _isSynthesizing.value = false }
                            pcmChannel.close(producerFailure)
                        }
                    }

                    var track: AudioTrack? = null
                    var audioStreamCompleted = false
                    try {
                        val sampleRate = KokoroOnnxEngine.SAMPLE_RATE_HZ
                        val minBufBytes = AudioTrack.getMinBufferSize(
                            sampleRate,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_FLOAT
                        ).coerceAtLeast(sampleRate * 4 / 5)
                        val playbackTrack = createStreamingAudioTrack(sampleRate, minBufBytes)
                        track = playbackTrack
                        activeAudioTrack = playbackTrack
                        playbackTrack.play()

                        val frameSliceSize = 1200 // 50ms slices at 24kHz
                        for (pcmChunk in pcmChannel) {
                            var offset = 0
                            while (offset < pcmChunk.size && kotlinx.coroutines.currentCoroutineContext().isActive) {
                                val count = minOf(frameSliceSize, pcmChunk.size - offset)
                                var sumSq = 0f
                                for (i in offset until (offset + count)) {
                                    val s = pcmChunk[i]
                                    sumSq += s * s
                                }
                                val rms = sqrt(sumSq / count.toFloat()).coerceIn(0f, 1f)
                                publishIfCurrent(playbackGeneration) {
                                    _speechAmplitude.value = (rms * 3.2f).coerceIn(0f, 1f)
                                }

                                val written = playbackTrack.write(pcmChunk, offset, count, AudioTrack.WRITE_BLOCKING)
                                if (written < 0) break
                                offset += count
                            }
                        }
                        audioStreamCompleted = true
                    } finally {
                        producerJob.cancel()
                        publishIfCurrent(playbackGeneration) {
                            _speechAmplitude.value = 0f
                            _isSpeaking.value = false
                        }
                        releaseAudioTrack(track)
                        if (audioStreamCompleted) {
                            finishStreamingTurn(completionGeneration, playbackGeneration)
                        }
                    }
                    } else {
                    // System TTS Clause Streaming Fallback
                    publishIfCurrent(playbackGeneration) { _activeEngineLabel.value = "System TTS • Streaming" }
                    var clauseIdx = 0
                    withContext(Dispatchers.Main) {
                        systemTts?.stop()
                        systemTts?.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
                    }
                    for (rawClause in clauseChannel) {
                        if (!kotlinx.coroutines.currentCoroutineContext().isActive) break
                        val cleaned = misakiG2P.cleanMarkdownForSpeech(rawClause)
                        if (cleaned.isNotBlank() && isSystemTtsInitialized) {
                            val isFirst = clauseIdx == 0
                            clauseIdx++
                            withContext(Dispatchers.Main) {
                                publishIfCurrent(playbackGeneration) {
                                    _isSpeaking.value = true
                                    val mode = if (isFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                                    systemTts?.speak(cleaned, mode, null, "${turnPrefix}clause_$clauseIdx")
                                }
                            }
                        }
                    }
                    // Enqueue a tiny silent sentinel with "_last" so UtteranceProgressListener fires onDone
                    if (clauseIdx > 0 && isSystemTtsInitialized) {
                        withContext(Dispatchers.Main) {
                            publishIfCurrent(playbackGeneration) {
                                systemTts?.playSilentUtterance(40L, TextToSpeech.QUEUE_ADD, "${turnPrefix}end_last")
                            }
                        }
                    } else {
                        publishIfCurrent(playbackGeneration) { _isSpeaking.value = false }
                        finishStreamingTurn(completionGeneration, playbackGeneration)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                recoverStreamingTurn(completionGeneration, playbackGeneration, error, onError)
            }
        }
        activeSpeechJob = job
        job.start()
    }

    private suspend fun recoverStreamingTurn(
        completionGeneration: Long,
        playbackGeneration: Long,
        error: Exception,
        onError: (Throwable) -> Unit
    ) {
        var ownsStreamingTurn = false
        var inputAlreadyFinished = false
        val stillOwnsPlayback = publishIfCurrent(playbackGeneration) {
            if (activeSystemTtsTurn?.playbackGeneration == playbackGeneration) {
                ownsStreamingTurn = true
                _isSpeaking.value = false
                _isSynthesizing.value = false
                _speechAmplitude.value = 0f
                activeSystemUtterancePrefix = null
                streamingClauseChannel?.close()
                inputAlreadyFinished = streamingPlaybackCompletionGate.markPlaybackFailed(playbackGeneration)
                stopSystemTtsAmplitudeSimulation()
            }
        }
        if (!stillOwnsPlayback || !ownsStreamingTurn) return

        withContext(Dispatchers.Main) {
            publishIfCurrent(playbackGeneration) { systemTts?.stop() }
        }
        android.util.Log.e("TtsManager", "Voice-call speech playback failed", error)
        if (playbackGate.isCurrent(playbackGeneration)) {
            runCatching { onError(error) }
                .onFailure { android.util.Log.w("TtsManager", "Voice playback error handler failed", it) }
        }
        if (inputAlreadyFinished) finishStreamingTurn(completionGeneration, playbackGeneration)
    }

    fun enqueueStreamingClause(clause: String) {
        if (clause.isBlank()) return
        streamingClauseChannel?.trySend(clause)
    }

    @Synchronized
    private fun finishStreamingTurn(completionGeneration: Long, playbackGeneration: Long) {
        var callback: (() -> Unit)? = null
        val current = playbackGate.publishIfCurrent(playbackGeneration) {
            if (activeSystemTtsTurn?.completionGeneration == completionGeneration) {
                activeSystemTtsTurn = null
                activeSystemUtterancePrefix = null
                streamingPlaybackCompletionGate.complete(playbackGeneration)
            }
            callback = streamingCompletion.take(completionGeneration)
        }
        if (current) callback?.invoke()
    }

    @Synchronized
    fun finishStreamingTurn() {
        val turn = activeSystemTtsTurn ?: return
        streamingClauseChannel?.close()
        if (streamingPlaybackCompletionGate.markInputFinished(turn.playbackGeneration)) {
            finishStreamingTurn(turn.completionGeneration, turn.playbackGeneration)
        }
    }

    private fun publishIfCurrent(playbackGeneration: Long, publish: () -> Unit): Boolean =
        playbackGate.publishIfCurrent(playbackGeneration, publish)

    private fun createStreamingAudioTrack(sampleRate: Int, bufferSizeBytes: Int): AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSizeBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

    private fun releaseAudioTrack(track: AudioTrack?) {
        if (track == null) return
        runCatching { track.stop() }
        runCatching { track.release() }
        if (activeAudioTrack === track) activeAudioTrack = null
    }

    @Synchronized
    fun stop() {
        playbackGate.invalidate()
        streamingClauseChannel?.close()
        streamingClauseChannel = null
        activeSystemTtsTurn = null
        activeSystemUtterancePrefix = null
        streamingPlaybackCompletionGate.invalidate()
        streamingCompletion.clear()
        stopSystemTtsAmplitudeSimulation()
        activeSpeechJob?.cancel()
        activeSpeechJob = null
        _isSynthesizing.value = false
        _isSpeaking.value = false
        _speechAmplitude.value = 0f

        activeAudioTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.stop()
            }
        }
        systemTts?.stop()
    }

    suspend fun release() {
        stop()
        onnxEngine.release()
        withContext(Dispatchers.Main) {
            systemTts?.shutdown()
            systemTts = null
            isSystemTtsInitialized = false
        }
        scope.cancel()
    }
}
