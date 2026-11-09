package com.birkneo.Renai.data

import java.util.UUID

enum class MessageRole {
    USER, ASSISTANT
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val text: String,
    val imageUri: String? = null,
    val audioUri: String? = null,
    val documentName: String? = null,
    val documentText: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isThinking: Boolean = false
)

data class TextDocumentAttachment(
    val name: String,
    val text: String
)
