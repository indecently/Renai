package com.birkneo.Renai

import com.birkneo.Renai.util.HuggingFaceClient
import com.birkneo.Renai.ai.HFLfs
import com.birkneo.Renai.ai.HFModelTreeEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HuggingFaceDownloadTest {

    @Test
    fun verifiesSha256ForCompletedLocalFiles() = runBlocking {
        val file = File.createTempFile("renai-model-checksum", ".bin")
        try {
            file.writeBytes("abc".toByteArray(Charsets.UTF_8))
            assertTrue(
                HuggingFaceClient.fileMatchesSha256(
                    file,
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
                )
            )
            assertFalse(
                HuggingFaceClient.fileMatchesSha256(
                    file,
                    "0000000000000000000000000000000000000000000000000000000000000000"
                )
            )
            assertFalse(HuggingFaceClient.fileMatchesSha256(file, "not-a-sha256"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsSha256FromBothHubMetadataFieldShapes() {
        val directHash = Json.decodeFromString<HFLfs>("""{"sha256":"${"a".repeat(64)}"}""")
        val treeOid = Json.decodeFromString<HFLfs>("""{"oid":"${"b".repeat(64)}"}""")
        val treeEntry = Json.decodeFromString<HFModelTreeEntry>(
            """{"path":"weights/model.gguf","size":3,"lfs":{"oid":"${"c".repeat(64)}"}}"""
        )

        assertEquals("a".repeat(64), directHash.checksumSha256)
        assertEquals("b".repeat(64), treeOid.checksumSha256)
        assertEquals("weights/model.gguf", treeEntry.path)
        assertEquals("c".repeat(64), treeEntry.lfs?.checksumSha256)
    }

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
