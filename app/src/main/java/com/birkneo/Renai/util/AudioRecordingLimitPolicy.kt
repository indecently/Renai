package com.birkneo.Renai.util

import kotlin.math.min

internal object AudioRecordingLimitPolicy {
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNEL_COUNT = 1
    const val BITS_PER_SAMPLE = 16
    const val MAX_DURATION_MILLIS = 10 * 60 * 1_000L
    val MAX_PCM_BYTES = SAMPLE_RATE_HZ.toLong() * CHANNEL_COUNT *
        (BITS_PER_SAMPLE / 8) * MAX_DURATION_MILLIS / 1_000L

    fun samplesAllowed(requestedSamples: Int, writtenPcmBytes: Long): Int {
        require(requestedSamples >= 0) { "Requested sample count cannot be negative." }
        val remainingSamples = ((MAX_PCM_BYTES - writtenPcmBytes).coerceAtLeast(0L) / (BITS_PER_SAMPLE / 8))
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        return min(requestedSamples, remainingSamples)
    }

    fun hasReachedLimit(writtenPcmBytes: Long): Boolean = writtenPcmBytes >= MAX_PCM_BYTES
}
