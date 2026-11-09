package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage

/** Adds a small recent exchange to retrieval queries so short follow-ups retain their referents. */
internal object ContextualRetrievalQuery {
    private const val RECENT_MESSAGE_COUNT = 2
    private const val MAX_CHARS_PER_MESSAGE = 180

    fun build(
        currentQuery: String,
        recentMessagesChronological: List<ChatMessage>,
        excludeMessageId: String? = null
    ): String {
        if (currentQuery.isBlank()) return currentQuery

        val recentContext = recentMessagesChronological
            .filter { it.id != excludeMessageId && it.text.isNotBlank() }
            .takeLast(RECENT_MESSAGE_COUNT)
            .map { message ->
                val role = if (message.role == com.birkneo.Renai.data.MessageRole.USER) "User" else "Assistant"
                val snippet = message.text.trim().replace(Regex("\\s+"), " ").take(MAX_CHARS_PER_MESSAGE)
                "$role: $snippet"
            }
            .toList()

        if (recentContext.isEmpty()) return currentQuery
        return buildString {
            append(currentQuery)
            append("\n\n[RECENT EXCHANGE FOR RETRIEVAL]\n")
            append(recentContext.joinToString("\n"))
        }
    }
}
