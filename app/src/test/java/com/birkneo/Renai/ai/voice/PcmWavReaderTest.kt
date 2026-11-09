package com.birkneo.Renai.ai.voice

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class PcmWavReaderTest {

    @Test
    fun finalOnDeviceTranscriptTakesPriorityOverPartialRecognition() {
        assertEquals(
            "Final words",
            selectBestOnDeviceTranscript(listOf("Final words"), "Earlier partial words")
        )
    }

    @Test
    fun partialTranscriptSurvivesRecognitionFailureOrTimeout() {
        assertEquals("Keep these words", selectBestOnDeviceTranscript(null, " Keep these words "))
        assertNull(selectBestOnDeviceTranscript(listOf(" "), null))
    }

    @Test
    fun parsesRecordedPcmFormatAndLeavesStreamAtAudioPayload() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)
        val input = ByteArrayInputStream(buildWav(pcm))

        val format = PcmWavReader.readFormat(input)

        assertNotNull(format)
        assertEquals(1, format?.encoding)
        assertEquals(1, format?.channels)
        assertEquals(16_000, format?.sampleRate)
        assertEquals(16, format?.bitsPerSample)
        assertEquals(pcm.size.toLong(), format?.dataLengthBytes)
        assertArrayEquals(pcm, input.readBytes())
    }

    @Test
    fun skipsPaddedUnknownChunksBeforeFormat() {
        val pcm = byteArrayOf(10, 20, 30, 40)
        val input = ByteArrayInputStream(buildWav(pcm, includeOddSizedJunkChunk = true))

        val format = PcmWavReader.readFormat(input)

        assertNotNull(format)
        assertEquals(pcm.size.toLong(), format?.dataLengthBytes)
        assertArrayEquals(pcm, input.readBytes())
    }

    @Test
    fun rejectsInvalidOrTruncatedWavHeaders() {
        assertNull(PcmWavReader.readFormat(ByteArrayInputStream("not a wav".toByteArray())))
        assertNull(PcmWavReader.readFormat(ByteArrayInputStream(buildWav(byteArrayOf(1, 2)).copyOf(34))))
    }

    private fun buildWav(pcm: ByteArray, includeOddSizedJunkChunk: Boolean = false): ByteArray {
        val chunks = ByteArrayOutputStream()
        if (includeOddSizedJunkChunk) {
            chunks.write("JUNK".toByteArray())
            chunks.write(u32(3))
            chunks.write(byteArrayOf(7, 8, 9, 0)) // one padding byte
        }
        chunks.write("fmt ".toByteArray())
        chunks.write(u32(16))
        chunks.write(
            ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(1)
                .putShort(1)
                .putInt(16_000)
                .putInt(32_000)
                .putShort(2)
                .putShort(16)
                .array()
        )
        chunks.write("data".toByteArray())
        chunks.write(u32(pcm.size))
        chunks.write(pcm)
        if (pcm.size % 2 != 0) chunks.write(0)

        val body = chunks.toByteArray()
        return ByteArrayOutputStream().apply {
            write("RIFF".toByteArray())
            write(u32(body.size + 4))
            write("WAVE".toByteArray())
            write(body)
        }.toByteArray()
    }

    private fun u32(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}
