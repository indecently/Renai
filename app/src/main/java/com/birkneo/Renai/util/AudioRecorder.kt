package com.birkneo.Renai.util

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

class AudioRecorder(private val context: Context) {

    private val recordingLock = Any()
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private var recordingOutputFile: File? = null
    private val finalizingJobs = mutableMapOf<File, Job>()
    // The app singleton owns this I/O scope; each recording is stopped explicitly by its owner.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    private val sampleRate = AudioRecordingLimitPolicy.SAMPLE_RATE_HZ
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val bufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)

    @SuppressLint("MissingPermission")
    fun start(outputFile: File, onCaptureStopped: (String) -> Unit = {}): Boolean {
        return synchronized(recordingLock) {
            stopLocked(expectedOutputFile = null)
            if (bufferSize <= 0) {
                Log.e(TAG, "AudioRecord does not support the configured format: bufferSize=$bufferSize")
                return@synchronized false
            }

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    channelConfig,
                    audioFormat,
                    bufferSize
                )
            } catch (error: Exception) {
                Log.e(TAG, "Could not initialize audio capture", error)
                return@synchronized false
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                Log.e(TAG, "AudioRecord failed to initialize")
                return@synchronized false
            }
            try {
                record.startRecording()
            } catch (error: Exception) {
                record.release()
                Log.e(TAG, "Could not start audio capture", error)
                return@synchronized false
            }

            audioRecord = record
            recordingOutputFile = outputFile

            val job = scope.launch(start = CoroutineStart.LAZY) {
                var captureStopMessage: String? = null
                try {
                    FileOutputStream(outputFile).use { fos ->
                        // Write a placeholder header (44 bytes).
                        writeWavHeader(fos, channelConfig, sampleRate, audioFormat, 0)

                        val shortBuffer = ShortArray(bufferSize / 2)
                        var totalAudioLen = 0L

                        try {
                            while (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                if (AudioRecordingLimitPolicy.hasReachedLimit(totalAudioLen)) {
                                    captureStopMessage = MAX_DURATION_REACHED_MESSAGE
                                    break
                                }
                                val read = record.read(shortBuffer, 0, shortBuffer.size)
                                if (read > 0) {
                                    val samplesToWrite = AudioRecordingLimitPolicy.samplesAllowed(read, totalAudioLen)
                                    if (samplesToWrite == 0) {
                                        captureStopMessage = MAX_DURATION_REACHED_MESSAGE
                                        break
                                    }
                                    var sum = 0.0
                                    for (i in 0 until samplesToWrite) {
                                        sum += shortBuffer[i] * shortBuffer[i]
                                    }
                                    val rms = Math.sqrt(sum / samplesToWrite)
                                    _amplitude.value = ((rms.toFloat() / Short.MAX_VALUE) * 2f).coerceIn(0f, 1f)

                                    val byteBuffer = ByteArray(samplesToWrite * 2)
                                    for (i in 0 until samplesToWrite) {
                                        val sample = shortBuffer[i].toInt()
                                        byteBuffer[i * 2] = (sample and 0xff).toByte()
                                        byteBuffer[i * 2 + 1] = (sample shr 8 and 0xff).toByte()
                                    }
                                    fos.write(byteBuffer, 0, byteBuffer.size)
                                    totalAudioLen += byteBuffer.size
                                    if (samplesToWrite < read || AudioRecordingLimitPolicy.hasReachedLimit(totalAudioLen)) {
                                        captureStopMessage = MAX_DURATION_REACHED_MESSAGE
                                        break
                                    }
                                } else if (read < 0) {
                                    captureStopMessage = CAPTURE_READ_ERROR_MESSAGE
                                    break
                                } else {
                                    Thread.yield()
                                }
                            }
                        } finally {
                            // Finalize the WAV even when cancellation interrupts capture.
                            withContext(NonCancellable) {
                                try {
                                    fos.channel.position(0)
                                    writeWavHeader(fos, channelConfig, sampleRate, audioFormat, totalAudioLen)
                                    fos.flush()
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.e(TAG, "Could not save recorded audio", error)
                    captureStopMessage = CAPTURE_READ_ERROR_MESSAGE
                } finally {
                    if (synchronized(recordingLock) { recordingOutputFile == null }) {
                        _amplitude.value = 0f
                    }
                }

                captureStopMessage?.let { message ->
                    val ownsActiveRecording = synchronized(recordingLock) {
                        if (audioRecord === record && recordingOutputFile == outputFile) {
                            audioRecord = null
                            recordingJob = null
                            recordingOutputFile = null
                            true
                        } else {
                            false
                        }
                    }
                    if (ownsActiveRecording) {
                        runCatching { record.stop() }
                        runCatching { record.release() }
                        _amplitude.value = 0f
                        val userMessage = if (outputFile.isFile && outputFile.length() > WAV_HEADER_BYTES) {
                            message
                        } else {
                            "Recording stopped before any audio could be saved. Try recording again."
                        }
                        onCaptureStopped(userMessage)
                    }
                }
            }
            recordingJob = job
            job.start()
            true
        }
    }

    fun stop() {
        synchronized(recordingLock) {
            stopLocked(expectedOutputFile = null)
        }
    }

    /** Stops capture and waits until the WAV header is finalized before callers read or copy it. */
    suspend fun stopAndFinalize(expectedOutputFile: File? = null) {
        val job = synchronized(recordingLock) {
            stopLocked(expectedOutputFile)
        }
        job?.join()
    }

    private fun stopLocked(expectedOutputFile: File?): Job? {
        if (expectedOutputFile != null && recordingOutputFile != expectedOutputFile) {
            return finalizingJobs[expectedOutputFile]
        }

        val record = audioRecord
        val job = recordingJob
        val outputFile = recordingOutputFile
        audioRecord = null
        recordingJob = null
        recordingOutputFile = null
        if (job != null && outputFile != null) {
            finalizingJobs[outputFile] = job
            job.invokeOnCompletion {
                synchronized(recordingLock) {
                    if (finalizingJobs[outputFile] === job) finalizingJobs.remove(outputFile)
                }
            }
        }
        try {
            record?.stop()
        } catch (_: Throwable) {}
        try {
            record?.release()
        } catch (_: Throwable) {}
        job?.cancel()
        _amplitude.value = 0f
        return job
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun writeWavHeader(
        out: FileOutputStream,
        channelConfig: Int,
        sampleRate: Int,
        audioFormat: Int,
        totalAudioLen: Long
    ) {
        val channels = if (channelConfig == AudioFormat.CHANNEL_IN_MONO) 1 else 2
        val bitDepth = if (audioFormat == AudioFormat.ENCODING_PCM_16BIT) 16 else 8
        val totalDataLen = totalAudioLen + 36
        val byteRate = (sampleRate * channels * bitDepth / 8).toLong()

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte() // RIFF
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = (totalDataLen shr 8 and 0xff).toByte()
        header[6] = (totalDataLen shr 16 and 0xff).toByte()
        header[7] = (totalDataLen shr 24 and 0xff).toByte()
        header[8] = 'W'.code.toByte() // WAVE
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte() // fmt 
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16 // length of fmt chunk
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // format = 1 (PCM)
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = (sampleRate shr 8 and 0xff).toByte()
        header[26] = (sampleRate shr 16 and 0xff).toByte()
        header[27] = (sampleRate shr 24 and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = (byteRate shr 8 and 0xff).toByte()
        header[30] = (byteRate shr 16 and 0xff).toByte()
        header[31] = (byteRate shr 24 and 0xff).toByte()
        header[32] = (channels * bitDepth / 8).toByte() // block align
        header[33] = 0
        header[34] = bitDepth.toByte() // bits per sample
        header[35] = 0
        header[36] = 'd'.code.toByte() // data
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = (totalAudioLen shr 8 and 0xff).toByte()
        header[42] = (totalAudioLen shr 16 and 0xff).toByte()
        header[43] = (totalAudioLen shr 24 and 0xff).toByte()
        out.write(header, 0, 44)
    }

    private companion object {
        const val TAG = "AudioRecorder"
        const val WAV_HEADER_BYTES = 44L
        const val MAX_DURATION_REACHED_MESSAGE =
            "Voice recording reached the 10-minute limit. The partial note is ready to send."
        const val CAPTURE_READ_ERROR_MESSAGE =
            "Microphone capture stopped unexpectedly. The partial note is ready to send."
    }
}
