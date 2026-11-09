package com.birkneo.Renai.ai.tts

internal data class TtsDownloadTransferPlan(
    val append: Boolean,
    val expectedStart: Long,
    val expectedResponseBytes: Long?,
    val expectedTotalBytes: Long?
)

internal object TtsDownloadTransferPolicy {
    fun resolve(
        responseCode: Int,
        existingBytes: Long,
        contentRange: String?,
        contentLength: Long
    ): TtsDownloadTransferPlan? {
        if (responseCode == 200) {
            val expectedLength = contentLength.takeIf { it >= 0L }
            return TtsDownloadTransferPlan(
                append = false,
                expectedStart = 0L,
                expectedResponseBytes = expectedLength,
                expectedTotalBytes = expectedLength
            )
        }
        if (responseCode != 206) return null

        val range = Regex("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$")
            .matchEntire(contentRange.orEmpty().trim()) ?: return null
        val start = range.groupValues[1].toLongOrNull() ?: return null
        val end = range.groupValues[2].toLongOrNull() ?: return null
        if (start != existingBytes || end < start) return null
        val responseBytes = end - start + 1L
        if (contentLength >= 0L && contentLength != responseBytes) return null
        val total = range.groupValues[3].takeUnless { it == "*" }?.toLongOrNull()
        if (total != null && end >= total) return null

        return TtsDownloadTransferPlan(
            append = true,
            expectedStart = start,
            expectedResponseBytes = responseBytes,
            expectedTotalBytes = total
        )
    }

    fun totalForUnsatisfiedRange(contentRange: String?): Long? =
        Regex("(?i)^bytes\\s+\\*/(\\d+)$")
            .matchEntire(contentRange.orEmpty().trim())
            ?.groupValues?.getOrNull(1)
            ?.toLongOrNull()
}
