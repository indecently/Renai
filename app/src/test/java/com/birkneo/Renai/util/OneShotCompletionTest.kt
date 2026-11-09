package com.birkneo.Renai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
