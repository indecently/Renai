package com.birkneo.Renai.ai.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VadTurnDetectorTest {

    @Test
    fun audioCaptureReadErrorsAreNotTreatedAsEmptyFrames() {
        assertEquals(AudioReadResult.DATA, VoiceSttEngine.classifyAudioReadResult(512))
        assertEquals(AudioReadResult.RETRY, VoiceSttEngine.classifyAudioReadResult(0))
        assertEquals(AudioReadResult.FAILURE, VoiceSttEngine.classifyAudioReadResult(-6))
    }

    @Test
    fun speechRecognitionNeverFallsBackToPotentiallyNetworkedRecognizer() {
        assertTrue(VoiceSttEngine.shouldAttemptOnDeviceSpeechRecognition(available = true, failedForTurn = false))
        assertFalse(VoiceSttEngine.shouldAttemptOnDeviceSpeechRecognition(available = false, failedForTurn = false))
        assertFalse(VoiceSttEngine.shouldAttemptOnDeviceSpeechRecognition(available = true, failedForTurn = true))
    }

    private fun VadTurnDetector.feed(prob: Float, frames: Int): List<VadTurnDetector.Event> =
        (0 until frames).map { process(prob) }.filter { it != VadTurnDetector.Event.NONE }

    @Test
    fun `short click below onset is ignored`() {
        val d = VadTurnDetector()
        assertTrue(d.feed(0.9f, 2).isEmpty())
        assertTrue(d.feed(0.0f, 5).isEmpty())
        assertFalse(d.inSpeech)
    }

    @Test
    fun `speech start then end after hangover`() {
        val d = VadTurnDetector(hangoverMs = 640)
        assertEquals(listOf(VadTurnDetector.Event.SPEECH_START), d.feed(0.9f, 3))
        assertTrue(d.feed(0.9f, 30).isEmpty()) // ~1 s of speech
        assertTrue(d.feed(0.1f, 19).isEmpty()) // 608 ms pause: still in turn
        assertEquals(listOf(VadTurnDetector.Event.SPEECH_END), d.feed(0.1f, 1))
    }

    @Test
    fun `mid-sentence pause shorter than hangover does not end the turn`() {
        val d = VadTurnDetector(hangoverMs = 750)
        d.feed(0.9f, 10)
        assertTrue(d.feed(0.1f, 15).isEmpty()) // 480 ms breath
        assertTrue(d.feed(0.8f, 10).isEmpty())
        assertTrue(d.inSpeech)
    }

    @Test
    fun `soft syllables between thresholds keep the turn alive`() {
        val d = VadTurnDetector(startThreshold = 0.55f, endThreshold = 0.35f, hangoverMs = 320)
        d.feed(0.9f, 5)
        assertTrue(d.feed(0.45f, 40).isEmpty())
        assertTrue(d.inSpeech)
    }

    @Test
    fun `too-short burst is discarded not committed`() {
        val d = VadTurnDetector(minSpeechMs = 300, hangoverMs = 320)
        d.feed(0.9f, 4) // 128 ms
        val events = d.feed(0.0f, 10)
        assertEquals(listOf(VadTurnDetector.Event.DISCARDED), events)
    }

    @Test
    fun `adaptive energy vad adapts to steady noise floor and flags louder speech`() {
        val vad = AdaptiveEnergyVad()
        val noise = FloatArray(512) { (if (it % 2 == 0) 1 else -1) * 0.003f }
        repeat(200) { vad.speechProbability(noise) }
        assertTrue(vad.speechProbability(noise) < 0.2f)
        val voice = FloatArray(512) { (0.2 * sin(2 * PI * 220 * it / 16000.0)).toFloat() }
        assertTrue(vad.speechProbability(voice) > 0.8f)
    }
}
