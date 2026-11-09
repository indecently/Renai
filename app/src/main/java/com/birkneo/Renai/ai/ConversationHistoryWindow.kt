package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage

/** Selects the newest contiguous transcript suffix that fits the engine's estimated input budget. */
object ConversationHistoryWindow {
    private const val MESSAGE_OMISSION_MARKER = "\n[middle omitted]\n"

    fun selectMostRecent(
        chronologicalMessages: List<ChatMessage>,
        tokenBudget: Int,
        estimateTokens: (String) -> Int
    ): List<String> {
        if (tokenBudget <= 0 || chronologicalMessages.isEmpty()) return emptyList()

        val newestFirst = mutableListOf<String>()
        var usedTokens = 0
        for (message in chronologicalMessages.asReversed()) {
            val formatted = formatMessage(message)
            val messageTokens = estimateTokens("$formatted\n").coerceAtLeast(0)
            if (usedTokens + messageTokens > tokenBudget) {
                if (newestFirst.isEmpty()) {
                    fitMessageToBudget(message, tokenBudget, estimateTokens)?.let(newestFirst::add)
                }
                break
            }
            newestFirst += formatted
            usedTokens += messageTokens
        }
        return newestFirst.asReversed()
    }

    internal fun formatMessage(message: ChatMessage): String {
        val body = listOf(message.text.trim(), attachmentMarkers(message))
            .filter(String::isNotBlank)
            .joinToString(" ")
        return "${message.role}: $body"
    }

    private fun fitMessageToBudget(
        message: ChatMessage,
        tokenBudget: Int,
        estimateTokens: (String) -> Int
    ): String? {
        val rolePrefix = "${message.role}: "
        val text = message.text.trim()
        val attachments = attachmentMarkers(message).let { if (it.isBlank()) "" else " $it" }
        if (text.isEmpty()) {
            return (rolePrefix + attachments.trimStart())
                .takeIf { estimateTokens("$it\n").coerceAtLeast(0) <= tokenBudget }
        }

        var low = 1
        var high = text.length
        var best: String? = null
        while (low <= high) {
            val visibleChars = low + (high - low) / 2
            val candidate = rolePrefix + excerptText(text, visibleChars) + attachments
            if (estimateTokens("$candidate\n").coerceAtLeast(0) <= tokenBudget) {
                best = candidate
                low = visibleChars + 1
            } else {
                high = visibleChars - 1
            }
        }
        return best
    }

    private fun attachmentMarkers(message: ChatMessage): String = buildList {
        if (message.imageUri != null) add("[image attached]")
        if (message.audioUri != null) add("[audio recording attached]")
    }.joinToString(" ")

    private fun excerptText(text: String, visibleChars: Int): String {
        if (visibleChars >= text.length) return text
        if (visibleChars <= MESSAGE_OMISSION_MARKER.length) return text.takeLast(visibleChars)

        val contentChars = visibleChars - MESSAGE_OMISSION_MARKER.length
        val prefixChars = (contentChars + 1) / 2
        val suffixChars = contentChars - prefixChars
        return text.take(prefixChars) + MESSAGE_OMISSION_MARKER + text.takeLast(suffixChars)
    }
}
