package com.birkneo.Renai.ai

import com.birkneo.Renai.data.ChatMessage

/** A durable summary of conversation turns already folded into the session context. */
data class ConversationContextDigest(
    val text: String = "",
    val throughTimestamp: Long = 0L,
    val throughMessageId: String = ""
)

/** Utilities for compacting old transcript turns without changing retrieval or LTM behavior. */
object ConversationContextCompactor {
    const val RECENT_MESSAGES_TO_KEEP = 24
    const val COMPACTION_BATCH_SIZE = 12
    const val MIN_MESSAGES_TO_COMPACT = 8
    const val MAX_MESSAGE_CHARS = 500
    const val MAX_DIGEST_CHARS = 6_400
    const val MAX_DIGEST_GENERATION_TOKENS = 1_600
    private const val MESSAGE_OMISSION_MARKER = "\n[middle omitted]\n"

    private val messageOrder = compareBy<ChatMessage>({ it.timestamp }, { it.id })

    fun selectMessagesToCompact(
        chronologicalMessages: List<ChatMessage>,
        digest: ConversationContextDigest,
        keepRecentCount: Int = RECENT_MESSAGES_TO_KEEP,
        batchSize: Int = COMPACTION_BATCH_SIZE
    ): List<ChatMessage> {
        if (keepRecentCount < 0 || batchSize <= 0) return emptyList()
        val ordered = chronologicalMessages.sortedWith(messageOrder)
        val olderMessages = ordered.dropLast(keepRecentCount)
        return olderMessages.asSequence()
            .filter { message ->
                message.timestamp > digest.throughTimestamp ||
                    (message.timestamp == digest.throughTimestamp && message.id > digest.throughMessageId)
            }
            .take(batchSize)
            .toList()
    }

    fun digestCharacterBudget(contextLimit: Int): Int = when {
        contextLimit >= 65_536 -> MAX_DIGEST_CHARS
        contextLimit >= 32_768 -> 4_800
        contextLimit >= 16_384 -> 3_200
        contextLimit >= 8_192 -> 1_600
        contextLimit >= 4_096 -> 1_400
        contextLimit >= 3_072 -> 1_000
        else -> 800
    }

    fun digestGenerationTokenBudget(contextLimit: Int): Int =
        (digestCharacterBudget(contextLimit) / 4 + 32).coerceAtMost(MAX_DIGEST_GENERATION_TOKENS)

    fun buildPrompt(
        previousDigest: String,
        messages: List<ChatMessage>,
        maxDigestChars: Int = MAX_DIGEST_CHARS
    ): String {
        val digestBudget = maxDigestChars.coerceIn(1, MAX_DIGEST_CHARS)
        val transcript = messages.joinToString("\n") { message ->
            val attachmentMarkers = buildList {
                if (message.imageUri != null) add("[image attached]")
                if (message.audioUri != null) add("[audio recording attached]")
            }
            val content = listOf(messageTextExcerpt(message.text), attachmentMarkers.joinToString(" "))
                .filter(String::isNotBlank)
                .joinToString(" ")
            "${message.role}: $content"
        }.take(6_400)
        val prior = previousDigest.trim().take(digestBudget)
        return buildString {
            appendLine("Create a compact continuity note for this ongoing conversation.")
            appendLine("Preserve concrete project names, decisions, preferences, constraints, identifiers, and unresolved tasks that may matter later.")
            appendLine("Do not invent facts. Merge the prior note with the new transcript, remove repetition, and keep the result under $digestBudget characters.")
            if (prior.isNotBlank()) {
                appendLine("PRIOR CONTINUITY NOTE:")
                appendLine(prior)
            }
            appendLine("NEW OLDER TURNS:")
            append(transcript)
        }
    }

    fun canCompact(messages: List<ChatMessage>): Boolean = messages.size >= MIN_MESSAGES_TO_COMPACT

    /** Whether an edit or deletion changes transcript content already represented by this digest. */
    fun isIncludedInDigest(message: ChatMessage, digest: ConversationContextDigest): Boolean {
        if (digest.text.isBlank()) return false
        return message.timestamp < digest.throughTimestamp ||
            (message.timestamp == digest.throughTimestamp && message.id <= digest.throughMessageId)
    }

    /** Rebinds a copied digest watermark to the copied message at the same transcript boundary. */
    fun rebaseDigestForCopiedMessages(
        digest: ConversationContextDigest,
        originalMessages: List<ChatMessage>,
        copiedMessages: List<ChatMessage>
    ): ConversationContextDigest {
        if (digest.text.isBlank() || originalMessages.isEmpty() || originalMessages.size != copiedMessages.size) {
            return ConversationContextDigest()
        }
        val orderedOriginal = originalMessages.sortedWith(messageOrder)
        val orderedCopied = copiedMessages
        val throughIndex = orderedOriginal.indexOfLast { message ->
            message.timestamp < digest.throughTimestamp ||
                (message.timestamp == digest.throughTimestamp && message.id <= digest.throughMessageId)
        }
        if (throughIndex < 0) return ConversationContextDigest()
        val copiedBoundary = orderedCopied.getOrNull(throughIndex) ?: return ConversationContextDigest()
        return ConversationContextDigest(
            text = digest.text.take(MAX_DIGEST_CHARS),
            throughTimestamp = copiedBoundary.timestamp,
            throughMessageId = copiedBoundary.id
        )
    }

    private fun messageTextExcerpt(text: String): String {
        val normalized = text.trim()
        if (normalized.length <= MAX_MESSAGE_CHARS) return normalized

        val contentBudget = MAX_MESSAGE_CHARS - MESSAGE_OMISSION_MARKER.length
        val prefixChars = (contentBudget + 1) / 2
        val suffixChars = contentBudget - prefixChars
        return normalized.take(prefixChars) + MESSAGE_OMISSION_MARKER + normalized.takeLast(suffixChars)
    }
}
