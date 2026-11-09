package com.birkneo.Renai.ai.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.coroutines.resume

/** Transcribes recorded 16 kHz mono voice notes using Android's on-device recognizer only. */
class RecordedAudioTranscriber(context: Context) {
    private val appContext = context.applicationContext

    suspend fun transcribe(uriString: String): String? {
        val onDeviceAvailable = withContext(Dispatchers.Main.immediate) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }
                .getOrDefault(false)
        }
        if (!onDeviceAvailable) return null

        val wav = withContext(Dispatchers.IO) { openSupportedWav(uriString) } ?: return null
        return try {
            withContext(Dispatchers.Main.immediate) { recognize(wav) }
        } finally {
            withContext(Dispatchers.IO) { runCatching { wav.input.close() } }
        }
    }

    private fun openSupportedWav(uriString: String): PreparedWav? {
        val input = try {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                null, "" -> FileInputStream(uriString)
                "file" -> FileInputStream(uri.path ?: return null)
                else -> appContext.contentResolver.openInputStream(uri) ?: return null
            }
        } catch (error: Exception) {
            Log.w(TAG, "Unable to open recorded audio", error)
            return null
        }

        val format = runCatching { PcmWavReader.readFormat(input) }.getOrNull()
        val isSupported = format?.let {
            it.encoding == PCM_ENCODING &&
                it.channels == MONO_CHANNELS &&
                it.sampleRate == SAMPLE_RATE &&
                it.bitsPerSample == PCM_BITS_PER_SAMPLE &&
                it.dataLengthBytes > 0L
        } == true
        if (!isSupported) {
            runCatching { input.close() }
            return null
        }
        return PreparedWav(input, requireNotNull(format))
    }

    private suspend fun recognize(wav: PreparedWav): String? =
        suspendCancellableCoroutine { continuation ->
            var completed = false
            var recognizer: SpeechRecognizer? = null
            var readDescriptor: ParcelFileDescriptor? = null
            var writer: OutputStream? = null
            var writerJob: Job? = null
            var timeoutJob: Job? = null
            var latestPartialTranscript: String? = null

            fun cleanup() {
                writerJob?.cancel()
                timeoutJob?.cancel()
                runCatching { writer?.close() }
                runCatching { recognizer?.cancel() }
                runCatching { recognizer?.destroy() }
                runCatching { readDescriptor?.close() }
                writerJob = null
                timeoutJob = null
                writer = null
                recognizer = null
                readDescriptor = null
            }

            fun complete(transcript: String?) {
                if (completed) return
                completed = true
                cleanup()
                if (continuation.isActive) continuation.resume(transcript?.trim()?.ifBlank { null })
            }

            try {
                val pipe = ParcelFileDescriptor.createPipe()
                readDescriptor = pipe[0]
                writer = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                val localRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                recognizer = localRecognizer
                localRecognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    override fun onPartialResults(partialResults: Bundle?) {
                        latestPartialTranscript = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            ?.ifBlank { null }
                    }

                    override fun onResults(results: Bundle?) {
                        val candidates = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val transcript = selectBestOnDeviceTranscript(candidates, latestPartialTranscript)
                        Log.i(
                            TAG,
                            "On-device recognition returned ${candidates?.size ?: 0} candidates; " +
                                "usableTranscript=${!transcript.isNullOrBlank()}"
                        )
                        complete(transcript)
                    }

                    override fun onError(error: Int) {
                        Log.i(TAG, "On-device recognition ended with error=$error")
                        complete(latestPartialTranscript)
                    }
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readDescriptor)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, MONO_CHANNELS)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
                }
                localRecognizer.startListening(intent)

                val bytesPerSecond = SAMPLE_RATE * MONO_CHANNELS * (PCM_BITS_PER_SAMPLE / 8)
                val durationMs = wav.format.dataLengthBytes * 1_000L / bytesPerSecond
                val timeoutMs = (durationMs * 2L + 15_000L).coerceIn(20_000L, 90_000L)
                if (!completed) {
                    timeoutJob = CoroutineScope(continuation.context).launch(Dispatchers.Main.immediate) {
                        delay(timeoutMs)
                        Log.w(TAG, "On-device recognition timed out")
                        complete(latestPartialTranscript)
                    }

                    val output = requireNotNull(writer)
                    writerJob = CoroutineScope(continuation.context).launch(Dispatchers.IO) {
                        var remaining = wav.format.dataLengthBytes
                        val buffer = ByteArray(8_192)
                        try {
                            while (remaining > 0L && isActive) {
                                val count = wav.input.read(
                                    buffer,
                                    0,
                                    minOf(buffer.size.toLong(), remaining).toInt()
                                )
                                if (count <= 0) break
                                output.write(buffer, 0, count)
                                remaining -= count
                            }
                            output.flush()
                            if (remaining > 0L) {
                                withContext(Dispatchers.Main.immediate) { complete(latestPartialTranscript) }
                            }
                        } catch (error: Exception) {
                            if (isActive) {
                                Log.w(TAG, "Unable to stream recorded audio to recognizer", error)
                                withContext(Dispatchers.Main.immediate) { complete(null) }
                            }
                        } finally {
                            runCatching { output.close() }
                        }
                    }
                }

                continuation.invokeOnCancellation {
                    CoroutineScope(Dispatchers.Main.immediate).launch {
                        if (!completed) {
                            completed = true
                            cleanup()
                        }
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "On-device recognition could not start", error)
                complete(null)
            }
        }

    private data class PreparedWav(val input: InputStream, val format: PcmWavFormat)

    private companion object {
        const val TAG = "RecordedAudioTranscriber"
        const val PCM_ENCODING = 1
        const val MONO_CHANNELS = 1
        const val SAMPLE_RATE = 16_000
        const val PCM_BITS_PER_SAMPLE = 16
    }
}

internal fun selectBestOnDeviceTranscript(candidates: List<String>?, partialTranscript: String?): String? =
    candidates
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.ifBlank { null }
        ?: partialTranscript?.trim()?.ifBlank { null }
