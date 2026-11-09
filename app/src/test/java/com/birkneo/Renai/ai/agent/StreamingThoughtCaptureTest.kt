package com.birkneo.Renai.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamingThoughtCaptureTest {
    @Test
    fun capturesThoughtTagsSplitAcrossTokenBoundariesAndPublishesBatchedText() {
        val output = StringBuilder()
        val capture = StreamingThoughtCapture(publishGrowthChars = 4)

        output.append("<th")
        assertNull(capture.update(output))
        output.append("ought>Plan")
        assertEquals("Plan", capture.update(output))
        output.append(" now</th")
        assertEquals("Plan now", capture.update(output))
        output.append("ought>ignored")
        assertEquals("Plan now", capture.update(output))
        assertNull(capture.update(output))
    }

    @Test
    fun supportsTheAlternateThinkTagAndIgnoresResponsesWithoutThoughts() {
        val capture = StreamingThoughtCapture(publishGrowthChars = 3)
        val output = StringBuilder("plain response")
        assertNull(capture.update(output))

        output.append("<think>ABC")
        assertEquals("ABC", capture.update(output))
        output.append("DEF</think>")
        assertEquals("ABCDEF", capture.update(output))
    }
}
