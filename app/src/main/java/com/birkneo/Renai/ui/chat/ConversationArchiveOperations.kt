package com.birkneo.Renai.ui.chat

import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.util.LocalTextDocumentReader
import com.birkneo.Renai.util.MediaPersistenceManager
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Restores an explicit conversation archive as a new, regular chat. */
internal suspend fun ChatViewModel.restoreConversationArchive(
    archive: ExtractedConversationArchive
): ChatSession {
    val persistedMedia = mutableListOf<String>()
    try {
        var previousTimestamp = Long.MIN_VALUE
        val messages = archive.messages.map { source ->
            val timestamp = maxOf(source.timestamp, previousTimestamp + 1L)
            previousTimestamp = timestamp
            ChatMessage(
                id = UUID.randomUUID().toString(),
                role = source.role,
                text = source.text,
                imageUri = source.imageEntry?.let { entry ->
                    persistArchiveAttachment(archive, entry).also(persistedMedia::add)
                },
                audioUri = source.audioEntry?.let { entry ->
                    persistArchiveAttachment(archive, entry).also(persistedMedia::add)
                },
                documentName = source.documentName,
                documentText = source.documentEntry?.let { entry ->
                    val file = archive.attachments[entry] ?: error("A document attachment is missing.")
                    require(file.length() <= LocalTextDocumentReader.MAX_DOCUMENT_BYTES) {
                        "A text attachment exceeds RenAI's supported document size."
                    }
                    file.readText(StandardCharsets.UTF_8)
                },
                timestamp = timestamp
            )
        }
        val session = ChatSession(
            id = UUID.randomUUID().toString(),
            title = "${archive.title} (Imported)".take(180),
            timestamp = System.currentTimeMillis(),
            isIncognito = false,
            persona = archive.persona,
            isReasoningMode = archive.reasoningMode
        )
        repository.insertSessionWithMessages(session, messages)
        return session
    } catch (error: Throwable) {
        persistedMedia.forEach { MediaPersistenceManager.deleteMedia(getApplication(), it) }
        throw error
    }
}

private fun ChatViewModel.persistArchiveAttachment(
    archive: ExtractedConversationArchive,
    entryName: String
): String {
    val source = archive.attachments[entryName] ?: error("An image or audio attachment is missing.")
    val persisted = FileInputStream(source).use { input ->
        MediaPersistenceManager.persistStreamOrThrow(
            input = input,
            mediaDirectory = File(getApplication<android.app.Application>().filesDir, "media"),
            extension = source.extension
        )
    }
    return persisted.absolutePath
}
