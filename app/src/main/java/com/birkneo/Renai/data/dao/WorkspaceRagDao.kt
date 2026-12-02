package com.birkneo.Renai.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.birkneo.Renai.data.entity.WorkspaceChunkVectorCache
import com.birkneo.Renai.data.entity.WorkspaceChunkEntity

@Dao
interface WorkspaceRagDao {

    @Query("SELECT chunkKey, startLine, endLine, embeddingBlob FROM workspace_chunks WHERE projectId = :projectId")
    suspend fun getChunkVectorsForProject(projectId: String): List<WorkspaceChunkVectorCache>

    @Query("SELECT * FROM workspace_chunks WHERE chunkKey = :chunkKey LIMIT 1")
    suspend fun getChunkByKey(chunkKey: String): WorkspaceChunkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunk(chunk: WorkspaceChunkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<WorkspaceChunkEntity>)

    @Query("DELETE FROM workspace_chunks WHERE projectId = :projectId AND filePath = :filePath")
    suspend fun deleteChunksForFile(projectId: String, filePath: String)

    @Query("DELETE FROM workspace_chunks WHERE projectId = :projectId AND chunkKey IN (:staleChunkKeys)")
    suspend fun deleteChunksByKeys(projectId: String, staleChunkKeys: List<String>)

    @Query("DELETE FROM workspace_chunks WHERE projectId = :projectId")
    suspend fun deleteChunksForProject(projectId: String)

    /**
     * Compile-time verified Room FTS query against `workspace_chunks_fts`.
     */
    @Query(
        """
        SELECT workspace_chunks.* FROM workspace_chunks
        JOIN workspace_chunks_fts ON workspace_chunks.rowid = workspace_chunks_fts.rowid
        WHERE workspace_chunks_fts MATCH :ftsQuery AND workspace_chunks.projectId = :projectId
        LIMIT :limit
        """
    )
    suspend fun searchChunksFts(projectId: String, ftsQuery: String, limit: Int): List<WorkspaceChunkEntity>

    /**
     * Native SQLite FTS5 query with weighted `bm25()` ranking against `workspace_files_fts5`.
     */
    @RawQuery(observedEntities = [WorkspaceChunkEntity::class])
    suspend fun searchChunksFts5Raw(query: SupportSQLiteQuery): List<WorkspaceChunkEntity>

    suspend fun searchChunksFts5Bm25(
        projectId: String,
        ftsQuery: String,
        limit: Int
    ): List<WorkspaceChunkEntity> {
        if (ftsQuery.isBlank()) return emptyList()
        if (com.birkneo.Renai.data.database.ChatDatabase.isFts5Available &&
            !com.birkneo.Renai.debug.DebugFaultHooks.shouldForceFts5Unavailable()
        ) {
            try {
                val sql = """
                    SELECT c.* FROM workspace_chunks c
                    JOIN workspace_files_fts5 f ON c.rowid = f.rowid
                    WHERE workspace_files_fts5 MATCH ? AND c.projectId = ?
                    ORDER BY bm25(workspace_files_fts5, 0.0, 0.0, 5.0, 3.0, 1.0) ASC
                    LIMIT ?
                """.trimIndent()
                return searchChunksFts5Raw(SimpleSQLiteQuery(sql, arrayOf<Any>(ftsQuery, projectId, limit)))
            } catch (_: Throwable) {
                // Fall through to Room FTS4 query
            }
        }
        return try {
            searchChunksFts(projectId, ftsQuery, limit)
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
