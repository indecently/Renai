package com.birkneo.Renai.ai.voice

import android.speech.SpeechRecognizer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordedAudioTranscriberInstrumentedTest {
    @Test
    fun transcribesSyntheticRecordedSpeechOnDevice() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val appContext = instrumentation.targetContext
        assumeTrue(SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext))

        val audioFile = File(appContext.cacheDir, "voice-note-synthetic.wav")
        try {
            instrumentation.context.assets.open("voice-note-synthetic.wav").use { input ->
                audioFile.outputStream().use { output -> input.copyTo(output) }
            }
            val wavFormat = audioFile.inputStream().use(PcmWavReader::readFormat)
            assertNotNull("Synthetic WAV should have a readable PCM header", wavFormat)
            assertEquals(16_000, wavFormat?.sampleRate)
            assertEquals(1, wavFormat?.channels)
            assertEquals(16, wavFormat?.bitsPerSample)

            val transcript = withTimeout(100_000L) {
                RecordedAudioTranscriber(appContext).transcribe(audioFile.absolutePath)
            }

            val normalizedTranscript = transcript.orEmpty().lowercase()
            assertTrue(
                "On-device recognizer returned no useful speech: $transcript",
                normalizedTranscript.contains("voice") || normalizedTranscript.contains("recording")
            )
        } finally {
            audioFile.delete()
        }
    }
}
