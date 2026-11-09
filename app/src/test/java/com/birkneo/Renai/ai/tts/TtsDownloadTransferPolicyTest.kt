package com.birkneo.Renai.ai.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsDownloadTransferPolicyTest {
    @Test
    fun fullResponsePlanUsesContentLengthAsTheExpectedFileSize() {
        assertEquals(
            TtsDownloadTransferPlan(
                append = false,
                expectedStart = 0L,
                expectedResponseBytes = 1_024L,
                expectedTotalBytes = 1_024L
            ),
            TtsDownloadTransferPolicy.resolve(200, 80L, null, 1_024L)
        )
    }

    @Test
    fun resumedResponseMustMatchStartOffsetAndRangeLength() {
        assertEquals(
            TtsDownloadTransferPlan(true, 80L, 20L, 100L),
            TtsDownloadTransferPolicy.resolve(206, 80L, "bytes 80-99/100", 20L)
        )
        assertNull(TtsDownloadTransferPolicy.resolve(206, 80L, "bytes 79-99/100", 21L))
        assertNull(TtsDownloadTransferPolicy.resolve(206, 80L, "bytes 80-99/100", 19L))
        val unknownTotal = TtsDownloadTransferPolicy.resolve(206, 80L, "bytes 80-99/*", 20L)
        assertTrue(unknownTotal?.append == true)
        assertNull(unknownTotal?.expectedTotalBytes)
    }

    @Test
    fun unsatisfiedRangeOnlyCompletesWhenCallerConfirmsThePartialLength() {
        assertEquals(100L, TtsDownloadTransferPolicy.totalForUnsatisfiedRange("bytes */100"))
        assertNull(TtsDownloadTransferPolicy.totalForUnsatisfiedRange("bytes 80-99/100"))
    }
}
