package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The canonical vector-space names for [VectorEmbeddingEntity.space]. */
object VectorSpace {
    const val TEXT_256 = "TEXT_256"
    const val VISION_512 = "VISION_512"
}

/**
 * A single embedding vector for a memory, in a named space. Multi-space:
 * one memory can hold both a TEXT_256 (EmbeddingGemma, 256-d) and a VISION_512 (MediaPipe Image
 * Embedder, 512-d) row, distinguished by [space]. `vector` is a little-endian float32 blob
 * (1024 B for 256-d, 2048 B for 512-d). Structural equals/hashCode because of the blob field
 * (mirrors [EmbeddingEntity]). The `(memory_object_id, space, extractor_version)` uniqueness
 * lets a re-extraction upsert cleanly without colliding across spaces.
 */
@Entity(
    tableName = "vector_embedding",
    indices = [
        Index(value = ["memory_object_id"]),
        Index(value = ["space"]),
        Index(value = ["memory_object_id", "space", "extractor_version"], unique = true),
    ],
)
data class VectorEmbeddingEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "memory_object_id") val memoryObjectId: String,
    @ColumnInfo(name = "space") val space: String,
    @ColumnInfo(name = "dim") val dim: Int,
    @ColumnInfo(name = "vector", typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
    @ColumnInfo(name = "source_signal_id") val sourceSignalId: String?,
    @ColumnInfo(name = "extractor_version") val extractorVersion: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VectorEmbeddingEntity) return false
        return id == other.id &&
            memoryObjectId == other.memoryObjectId &&
            space == other.space &&
            dim == other.dim &&
            vector.contentEquals(other.vector) &&
            sourceSignalId == other.sourceSignalId &&
            extractorVersion == other.extractorVersion &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + memoryObjectId.hashCode()
        result = 31 * result + space.hashCode()
        result = 31 * result + dim
        result = 31 * result + vector.contentHashCode()
        result = 31 * result + (sourceSignalId?.hashCode() ?: 0)
        result = 31 * result + extractorVersion.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
