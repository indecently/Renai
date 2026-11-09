package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordingLimitPolicyTest {
    @Test
    fun capsTenMinuteMonoPcmAtExpectedByteCount() {
        assertEquals(19_200_000L, AudioRecordingLimitPolicy.MAX_PCM_BYTES)
    }

    @Test
    fun truncatesTheLastAudioReadAtTheExactLimit() {
        val bytesWritten = AudioRecordingLimitPolicy.MAX_PCM_BYTES - 2L
        val acceptedSamples = AudioRecordingLimitPolicy.samplesAllowed(
            requestedSamples = 4,
            writtenPcmBytes = bytesWritten
        )

        assertEquals(1, acceptedSamples)
        assertTrue(AudioRecordingLimitPolicy.hasReachedLimit(bytesWritten + acceptedSamples * 2L))
    }

    @Test
    fun acceptsNormalReadsAndRejectsNegativeSampleCounts() {
        assertEquals(1_024, AudioRecordingLimitPolicy.samplesAllowed(1_024, 0L))
        assertTrue(runCatching {
            AudioRecordingLimitPolicy.samplesAllowed(-1, 0L)
        }.isFailure)
    }
}
