package com.birkneo.Renai.ai.voice

import java.io.InputStream
import java.nio.charset.StandardCharsets

/** PCM WAV metadata; the input stream is left positioned at the first data byte. */
data class PcmWavFormat(
    val encoding: Int,
    val channels: Int,
    val sampleRate: Int,
    val bitsPerSample: Int,
    val dataLengthBytes: Long
)

/** Small streaming RIFF/WAVE reader for recorded audio; it does not buffer the PCM payload. */
object PcmWavReader {
    fun readFormat(input: InputStream): PcmWavFormat? {
        val riffHeader = readExactly(input, 12) ?: return null
        if (riffHeader.ascii(0, 4) != "RIFF" || riffHeader.ascii(8, 4) != "WAVE") return null

        var encoding: Int? = null
        var channels: Int? = null
        var sampleRate: Int? = null
        var bitsPerSample: Int? = null

        while (true) {
            val chunkHeader = readExactly(input, 8) ?: return null
            val chunkId = chunkHeader.ascii(0, 4)
            val chunkSize = chunkHeader.u32le(4)

            when (chunkId) {
                "fmt " -> {
                    if (chunkSize < 16L) return null
                    val fmt = readExactly(input, 16) ?: return null
                    encoding = fmt.u16le(0)
                    channels = fmt.u16le(2)
                    sampleRate = fmt.u32le(4).takeIf { it <= Int.MAX_VALUE }?.toInt()
                    bitsPerSample = fmt.u16le(14)
                    if (!skipExactly(input, chunkSize - 16L + (chunkSize and 1L))) return null
                }

                "data" -> {
                    if (chunkSize <= 0L) return null
                    return PcmWavFormat(
                        encoding = encoding ?: return null,
                        channels = channels ?: return null,
                        sampleRate = sampleRate ?: return null,
                        bitsPerSample = bitsPerSample ?: return null,
                        dataLengthBytes = chunkSize
                    )
                }

                else -> if (!skipExactly(input, chunkSize + (chunkSize and 1L))) return null
            }
        }
    }

    private fun readExactly(input: InputStream, size: Int): ByteArray? {
        val result = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(result, offset, size - offset)
            if (count <= 0) return null
            offset += count
        }
        return result
    }

    private fun skipExactly(input: InputStream, byteCount: Long): Boolean {
        var remaining = byteCount
        val scratch = ByteArray(4_096)
        while (remaining > 0) {
            val count = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (count <= 0) return false
            remaining -= count
        }
        return true
    }

    private fun ByteArray.ascii(offset: Int, count: Int): String =
        String(this, offset, count, StandardCharsets.US_ASCII)

    private fun ByteArray.u16le(offset: Int): Int =
        (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

    private fun ByteArray.u32le(offset: Int): Long =
        (this[offset].toLong() and 0xff) or
            ((this[offset + 1].toLong() and 0xff) shl 8) or
            ((this[offset + 2].toLong() and 0xff) shl 16) or
            ((this[offset + 3].toLong() and 0xff) shl 24)
}
