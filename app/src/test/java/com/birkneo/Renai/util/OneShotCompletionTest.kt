package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneShotCompletionTest {
    @Test
    fun completionCanOnlyBeConsumedOnce() {
        val completion = OneShotCompletion()
        var calls = 0
        completion.set { calls++ }

        completion.take()?.invoke()
        completion.take()?.invoke()

        assertEquals(1, calls)
    }

    @Test
    fun clearPreventsAStaleCompletionFromRunning() {
        val completion = OneShotCompletion()
        var calls = 0
        completion.set { calls++ }

        completion.clear()

        assertNull(completion.take())
        assertEquals(0, calls)
    }

    @Test
    fun aNewTurnReplacesAnUnconsumedCompletion() {
        val completion = OneShotCompletion()
        var oldCalls = 0
        var newCalls = 0
        completion.set { oldCalls++ }
        completion.set { newCalls++ }

        completion.take()?.invoke()

        assertEquals(0, oldCalls)
        assertEquals(1, newCalls)
    }

    @Test
    fun delayedPlatformEventsCannotMatchANewerVoiceTurn() {
        assertTrue(belongsToStreamingTtsTurn("voice_turn_8_clause_1", "voice_turn_8_"))
        assertFalse(belongsToStreamingTtsTurn("voice_turn_7_end_last", "voice_turn_8_"))
        assertFalse(belongsToStreamingTtsTurn("chunk_0_last", "voice_turn_8_"))
    }

    @Test
    fun completionFromAnOlderGenerationCannotConsumeTheCurrentCallback() {
        val completion = OneShotCompletion()
        var oldCalls = 0
        var currentCalls = 0
        val oldGeneration = completion.set { oldCalls++ }
        val currentGeneration = completion.set { currentCalls++ }

        completion.take(oldGeneration)?.invoke()
        completion.take(currentGeneration)?.invoke()

        assertEquals(0, oldCalls)
        assertEquals(1, currentCalls)
    }
}
