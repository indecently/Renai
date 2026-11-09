package com.birkneo.Renai.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.birkneo.Renai.ai.LtmConsolidator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Discrete relational Long-Term Memory (LTM) fact entity stored in Room (`session_ltm_facts`).
 *
 * Implements SOTA 2025/2026 cognitive memory persistence:
 * 1. Bi-temporal lifecycle tracking (`validAt` assertion time, `invalidAt` supersession/deletion time,
 *    and `supersededById` provenance link) so contradicted facts are invalidated non-destructively.
 * 2. Persistent dense vector storage (`embeddingBlob`) to avoid re-embedding unchanged LTM facts on every turn.
 * 3. Spaced reinforcement metadata (`accessCount`, `lastAccessedAt`) for Ebbinghaus stability boosting.
 */
@Entity(
    tableName = "session_ltm_facts",
    indices = [
        Index(value = ["sessionId", "invalidAt"]),
        Index(value = ["sessionId", "tag"])
    ]
)
data class LtmFactEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val tag: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val validAt: Long = System.currentTimeMillis(),
    val invalidAt: Long? = null,
    val supersededById: String? = null,
    val accessCount: Int = 0,
    val lastAccessedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val embeddingBlob: ByteArray = ByteArray(0)
) {
    /**
     * Formats this fact entity into its canonical `[TAG] content` line representation.
     */
    fun toTaggedLine(): String {
        val normalizedTag = if (tag.startsWith("[") && tag.endsWith("]")) tag else "[$tag]"
        val cleanBody = content.removePrefix(normalizedTag).trimStart(':', '-', ' ')
        return "$normalizedTag $cleanBody".trim()
    }

    fun isActive(): Boolean = invalidAt == null

    fun toFloatArray(): FloatArray {
        if (embeddingBlob.isEmpty() || embeddingBlob.size % 4 != 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(embeddingBlob).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val floats = FloatArray(buffer.remaining())
        buffer.get(floats)
        return floats
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LtmFactEntity) return false
        return id == other.id &&
            sessionId == other.sessionId &&
            tag == other.tag &&
            content == other.content &&
            createdAt == other.createdAt &&
            validAt == other.validAt &&
            invalidAt == other.invalidAt &&
            supersededById == other.supersededById &&
            accessCount == other.accessCount &&
            lastAccessedAt == other.lastAccessedAt &&
            embeddingBlob.contentEquals(other.embeddingBlob)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + sessionId.hashCode()
        result = 31 * result + tag.hashCode()
        result = 31 * result + content.hashCode()
        result = 31 * result + (invalidAt?.hashCode() ?: 0)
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

        fun fromTaggedLine(
            sessionId: String,
            taggedLine: String,
            now: Long = System.currentTimeMillis(),
            embedding: FloatArray = FloatArray(0),
            id: String = UUID.randomUUID().toString()
        ): LtmFactEntity {
            val normalized = LtmConsolidator.ensureCategoryTag(taggedLine.trim())
            val tagMatch = Regex("^(\\[[A-Z]+])\\s*(.*)").find(normalized)
            val tag = tagMatch?.groupValues?.getOrNull(1) ?: LtmConsolidator.TAG_FACT
            val body = tagMatch?.groupValues?.getOrNull(2)?.trim()?.ifEmpty { normalized } ?: normalized
            return LtmFactEntity(
                id = id,
                sessionId = sessionId,
                tag = tag,
                content = body,
                createdAt = now,
                validAt = now,
                invalidAt = null,
                supersededById = null,
                accessCount = 0,
                lastAccessedAt = now,
                embeddingBlob = fromFloatArray(embedding)
            )
        }
    }
}
