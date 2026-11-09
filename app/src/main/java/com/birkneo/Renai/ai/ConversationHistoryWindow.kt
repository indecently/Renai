package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage

/** Selects the newest contiguous transcript suffix that fits the engine's estimated input budget. */
object ConversationHistoryWindow {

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
            if (usedTokens + messageTokens > tokenBudget) break
            newestFirst += formatted
            usedTokens += messageTokens
        }
        return newestFirst.asReversed()
    }

    internal fun formatMessage(message: ChatMessage): String {
        val attachmentMarkers = buildList {
            if (message.imageUri != null) add("[image attached]")
            if (message.audioUri != null) add("[audio recording attached]")
        }
        val body = listOf(message.text.trim(), attachmentMarkers.joinToString(" "))
            .filter(String::isNotBlank)
            .joinToString(" ")
        return "${message.role}: $body"
    }
}
