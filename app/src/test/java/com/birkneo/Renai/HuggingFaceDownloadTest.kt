package com.birkneo.Renai

import com.birkneo.Renai.util.HuggingFaceClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceDownloadTest {

    @Test
    fun fullResponseRestartsFromZeroEvenWhenPartialDataExists() {
        val plan = HuggingFaceClient.resolveDownloadTransferPlan(
            responseCode = 200,
            existingBytes = 512,
            contentRange = null,
            contentLength = 2_048
        )

        assertEquals(false, plan?.append)
        assertEquals(0L, plan?.expectedStart)
        assertEquals(2_048L, plan?.totalBytes)
    }

    @Test
    fun partialResponseMustStartAtThePersistedOffset() {
        val valid = HuggingFaceClient.resolveDownloadTransferPlan(
            responseCode = 206,
            existingBytes = 512,
            contentRange = "bytes 512-1023/2048",
            contentLength = 512
        )
        val invalid = HuggingFaceClient.resolveDownloadTransferPlan(
            responseCode = 206,
            existingBytes = 512,
            contentRange = "bytes 400-1023/2048",
            contentLength = 624
        )

        assertTrue(valid?.append == true)
        assertEquals(512L, valid?.expectedStart)
        assertEquals(2_048L, valid?.totalBytes)
        assertNull(invalid)
    }

    @Test
    fun malformedRangesAndUnexpectedStatusAreRejected() {
        val unknownTotal = HuggingFaceClient.resolveDownloadTransferPlan(
            responseCode = 206,
            existingBytes = 10,
            contentRange = "bytes 10-19/*",
            contentLength = 10
        )
        assertEquals(10L, unknownTotal?.expectedStart)
        assertNull(unknownTotal?.totalBytes)
        assertNull(
            HuggingFaceClient.resolveDownloadTransferPlan(
                responseCode = 206,
                existingBytes = 10,
                contentRange = "not a content range",
                contentLength = 10
            )
        )
        assertFalse(
            HuggingFaceClient.resolveDownloadTransferPlan(
                responseCode = 500,
                existingBytes = 0,
                contentRange = null,
                contentLength = -1
            ) != null
        )
    }
}
