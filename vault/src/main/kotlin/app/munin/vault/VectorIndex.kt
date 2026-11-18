package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId

/**
 * On-device semantic index over Memory Object embeddings. It uses
 * a brute-force cosine kNN over the persisted vectors behind a swappable [Embedder]; the
 * index is always rebuildable from the source rows. A real ANN (sqlite-vec / USearch) can
 * replace the scan later without changing this contract.
 */
interface VectorIndex {
    /** Compute + persist the embedding for a memory's text (idempotent upsert by id). */
    suspend fun index(
        id: MemoryId,
        text: String,
    ): AppResult<Unit>

    /** k nearest neighbors to [text] by cosine similarity, closest first. */
    suspend fun query(
        text: String,
        k: Int = DEFAULT_K,
    ): AppResult<List<Neighbor>>

    suspend fun remove(id: MemoryId): AppResult<Unit>

    suspend fun size(): Long

    companion object {
        const val DEFAULT_K = 10
    }
}

/** A kNN hit: which memory, and how similar (cosine, 1.0 = identical). */
data class Neighbor(
    val id: MemoryId,
    val similarity: Float,
)

/**
 * Turns text into a fixed-dimension vector. The real impl is EmbeddingGemma (768-d → 256-d
 * Matryoshka) on the Google AI Edge stack; a deterministic stub stands in until the on-device
 * model is wired, so the whole vector path is testable without a model.
 */
interface Embedder {
    val modelId: String
    val dims: Int

    fun embed(text: String): FloatArray
}
