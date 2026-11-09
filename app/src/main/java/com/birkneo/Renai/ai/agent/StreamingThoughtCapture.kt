package com.birkneo.Renai.ai.agent

/** Incrementally finds a streamed thought block and publishes snapshots only after meaningful growth. */
internal class StreamingThoughtCapture(private val publishGrowthChars: Int = 16) {
    private var openingSearchCursor = 0
    private var closingSearchCursor = 0
    private var captureStart = -1
    private var closingTag: String? = null
    private var lastPublishedLength = 0
    private var finished = false

    init {
        require(publishGrowthChars > 0)
    }

    fun update(output: CharSequence): String? {
        if (finished || output.isEmpty()) return null

        if (closingTag == null) {
            val overlap = "<thought>".length - 1
            val searchStart = (openingSearchCursor - overlap).coerceAtLeast(0)
            val recentOutput = output.subSequence(searchStart, output.length).toString()
            val thoughtIndex = recentOutput.indexOf("<thought>", ignoreCase = true)
            val thinkIndex = recentOutput.indexOf("<think>", ignoreCase = true)
            val opening = when {
                thoughtIndex >= 0 && (thinkIndex < 0 || thoughtIndex <= thinkIndex) ->
                    thoughtIndex to "</thought>"
                thinkIndex >= 0 -> thinkIndex to "</think>"
                else -> null
            }
            if (opening == null) {
                openingSearchCursor = output.length
                return null
            }
            val openingTagLength = if (opening.second == "</thought>") "<thought>".length else "<think>".length
            captureStart = searchStart + opening.first + openingTagLength
            closingTag = opening.second
            closingSearchCursor = captureStart
        }

        val closeTag = closingTag ?: return null
        val searchStart = (closingSearchCursor - closeTag.length + 1).coerceAtLeast(captureStart)
        val recentOutput = output.subSequence(searchStart, output.length).toString()
        val closeIndex = recentOutput.indexOf(closeTag, ignoreCase = true)
        val partialCloseLength = if (closeIndex >= 0) 0 else trailingTagPrefixLength(recentOutput, closeTag)
        val contentEnd = if (closeIndex >= 0) searchStart + closeIndex else output.length - partialCloseLength
        if (closeIndex >= 0) {
            finished = true
        } else {
            closingSearchCursor = output.length
        }

        val contentLength = (contentEnd - captureStart).coerceAtLeast(0)
        if (!finished && contentLength - lastPublishedLength < publishGrowthChars) return null
        lastPublishedLength = contentLength
        return output.subSequence(captureStart, contentEnd).toString().trim()
    }

    private fun trailingTagPrefixLength(value: String, tag: String): Int {
        for (length in minOf(tag.length - 1, value.length) downTo 1) {
            if (value.regionMatches(value.length - length, tag, 0, length, ignoreCase = true)) {
                return length
            }
        }
        return 0
    }
}
