package com.birkneo.Renai.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "chat_sessions")
data class ChatSession(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val longTermMemory: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isIncognito: Boolean = false,
    val persona: String? = null,
    val imageUri: String? = null,
    val backgroundUri: String? = null,
    val isFavorite: Boolean = false,
    val isReasoningMode: Boolean = false,
    val conversationDigest: String? = null,
    @ColumnInfo(defaultValue = "0")
    val conversationDigestThroughTimestamp: Long = 0L,
    val conversationDigestThroughMessageId: String? = null
)
