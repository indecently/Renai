package com.birkneo.Renai.data.entity

import androidx.room.ColumnInfo

/** Small Room projection used to show a message match without loading full attachment text. */
data class ChatMessageSearchHit(
    @ColumnInfo(name = "sessionId") val sessionId: String,
    @ColumnInfo(name = "messageId") val messageId: String,
    @ColumnInfo(name = "snippet") val snippet: String,
    @ColumnInfo(name = "timestamp") val timestamp: Long
)
