package com.birkneo.Renai.data.entity

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions

/**
 * Room FTS virtual table backed by [WorkspaceChunkEntity] for lexical code search.
 * Room automatically generates synchronization triggers for this external-content table,
 * while [com.birkneo.Renai.data.database.ChatDatabase] also provisions a native SQLite FTS5
 * virtual table (`workspace_files_fts5`) with `bm25()` ranking.
 */
@Entity(tableName = "workspace_chunks_fts")
@Fts4(
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    contentEntity = WorkspaceChunkEntity::class
)
data class WorkspaceChunkFtsEntity(
    val filePath: String,
    val headerHint: String?,
    val content: String
)
