package com.birkneo.Renai.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingPlaybackCompletionGateTest {
    @Test
    fun failureWaitsForTheModelToFinishBeforeRearmingCall() {
        val gate = StreamingPlaybackCompletionGate()
        gate.begin(7L)

        assertFalse(gate.markPlaybackFailed(7L))
        assertTrue(gate.markInputFinished(7L))
    }

    @Test
    fun latePlaybackFailureCompletesWhenModelInputAlreadyEnded() {
        val gate = StreamingPlaybackCompletionGate()
        gate.begin(11L)

        assertFalse(gate.markInputFinished(11L))
        assertTrue(gate.markPlaybackFailed(11L))
    }

    @Test
    fun invalidatedTurnCannotCompleteAfterReplacement() {
        val gate = StreamingPlaybackCompletionGate()
        gate.begin(3L)
        gate.invalidate()
        gate.begin(4L)

        assertFalse(gate.markPlaybackFailed(3L))
        assertFalse(gate.markInputFinished(3L))
        assertFalse(gate.markPlaybackFailed(4L))
    }
}
