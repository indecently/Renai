package com.birkneo.Renai.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Persistent storage entity for workspace code chunks and their dense vector embeddings.
 * Synced with both Room's FTS virtual table and SQLite FTS5 for hybrid search.
 */
@Entity(
    tableName = "workspace_chunks",
    indices = [
        Index(value = ["projectId", "filePath"]),
        Index(value = ["chunkKey"], unique = true)
    ]
)
data class WorkspaceChunkEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "rowid")
    val rowid: Int = 0,
    val chunkKey: String,
    val projectId: String,
    val filePath: String,
    val startLine: Int,
    val endLine: Int,
    val headerHint: String? = null,
    val content: String,
    val contentHash: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val embeddingBlob: ByteArray,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toFloatArray(): FloatArray {
        if (embeddingBlob.isEmpty() || embeddingBlob.size % 4 != 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(embeddingBlob).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val floats = FloatArray(buffer.remaining())
        buffer.get(floats)
        return floats
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WorkspaceChunkEntity) return false
        return chunkKey == other.chunkKey &&
            projectId == other.projectId &&
            filePath == other.filePath &&
            startLine == other.startLine &&
            endLine == other.endLine &&
            contentHash == other.contentHash &&
            embeddingBlob.contentEquals(other.embeddingBlob)
    }

    override fun hashCode(): Int {
        var result = chunkKey.hashCode()
        result = 31 * result + contentHash.hashCode()
        result = 31 * result + embeddingBlob.contentHashCode()
        return result
    }

    companion object {
        fun fromFloatArray(vector: FloatArray): ByteArray {
            if (vector.isEmpty()) return ByteArray(0)
            val buffer = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in vector) {
                buffer.putFloat(v)
            }
            return buffer.array()
        }
    }
}

/** Minimal Room projection used during retrieval so full source text is not reloaded from SQLite. */
data class WorkspaceChunkVectorCache(
    val chunkKey: String,
    val startLine: Int,
    val endLine: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val embeddingBlob: ByteArray
) {
    fun toFloatArray(): FloatArray {
        if (embeddingBlob.isEmpty() || embeddingBlob.size % 4 != 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(embeddingBlob).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }
}
