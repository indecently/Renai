package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.data.entity.ChatSession
import java.time.Instant

/** Formats an explicit user-requested plain-text conversation export without private media paths. */
internal object ConversationExportFormatter {
    fun archiveFileName(title: String): String = fileName(title).removeSuffix(".md") + ".zip"

    fun fileName(title: String): String {
        val safeTitle = title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .filterNot { Character.isISOControl(it) }
            .trim()
            .trimEnd('.')
            .take(80)
            .ifBlank { "Renai conversation" }
        return "$safeTitle.md"
    }

    fun toMarkdown(session: ChatSession, messages: List<ChatMessage>): String =
        toMarkdown(session, messages, emptyMap())

    fun toMarkdown(
        session: ChatSession,
        messages: List<ChatMessage>,
        attachmentLinksByMessageId: Map<String, Map<String, String>>
    ): String = buildString {
        append("# ").append(session.title.lineSequence().joinToString(" ").trim()).append("\n\n")
        if (session.isIncognito) {
            append("> Exported from a temporary incognito session.\n\n")
        }
        messages.forEachIndexed { index, message ->
            if (index > 0) append("\n\n")
            append("## ")
                .append(if (message.role == MessageRole.USER) "User" else "Renai")
                .append(" — ")
                .append(Instant.ofEpochMilli(message.timestamp).toString())
                .append("\n\n")
            if (message.text.isNotBlank()) {
                append(message.text.trim())
            }
            if (message.imageUri != null) {
                if (message.text.isNotBlank()) append("\n\n")
                val link = attachmentLinksByMessageId[message.id]?.get("image")
                if (link == null) append("[Image attachment]") else append("![Image attachment]($link)")
            }
            if (message.audioUri != null) {
                if (message.text.isNotBlank() || message.imageUri != null) append("\n\n")
                val link = attachmentLinksByMessageId[message.id]?.get("audio")
                if (link == null) append("[Audio attachment]") else append("[Audio attachment]($link)")
            }
            if (message.documentName != null) {
                if (message.text.isNotBlank() || message.imageUri != null || message.audioUri != null) append("\n\n")
                append("[Text document attachment: ").append(message.documentName).append("]")
                attachmentLinksByMessageId[message.id]?.get("document")?.let { append("(").append(it).append(")") }
            }
        }
    }
}
