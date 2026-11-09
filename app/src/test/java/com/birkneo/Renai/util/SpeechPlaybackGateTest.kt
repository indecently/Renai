package com.birkneo.Renai.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPlaybackGateTest {
    @Test
    fun onlyNewestPlaybackCanPublishState() {
        val gate = SpeechPlaybackGate()

        val first = gate.begin()
        val second = gate.begin()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }

    @Test
    fun stopInvalidatesCurrentPlayback() {
        val gate = SpeechPlaybackGate()
        val current = gate.begin()

        gate.invalidate()

        assertFalse(gate.isCurrent(current))
    }
}
