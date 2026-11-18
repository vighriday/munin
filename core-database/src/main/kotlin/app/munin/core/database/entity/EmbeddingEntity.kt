package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A Memory Object's vector embedding. One row per memory, keyed by
 * `memory_id`. The vector is stored as a little-endian float32 blob with its dimensionality
 * so the app-side ANN/kNN index can reconstruct it; the index is always rebuildable from
 * these rows. It may store a stub/zero vector behind the swappable embedder interface.
 */
@Entity(tableName = "memory_embedding")
data class EmbeddingEntity(
    @PrimaryKey @ColumnInfo(name = "memory_id") val memoryId: String,
    @ColumnInfo(name = "dims") val dims: Int,
    @ColumnInfo(name = "model_id") val modelId: String,
    @ColumnInfo(name = "vector", typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    // ByteArray needs structural equals/hashCode for correct value semantics in tests/sets.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EmbeddingEntity) return false
        return memoryId == other.memoryId &&
            dims == other.dims &&
            modelId == other.modelId &&
            vector.contentEquals(other.vector) &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = memoryId.hashCode()
        result = 31 * result + dims
        result = 31 * result + modelId.hashCode()
        result = 31 * result + vector.contentHashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
