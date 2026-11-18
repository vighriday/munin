package app.munin.vault

import android.graphics.Bitmap
import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId

/**
 * On-device VISUAL semantic index over 512-d frame embeddings. The visual
 * sibling of [VectorIndex]: it embeds a captured keyframe via the [app.munin.core.ml.VisionEmbedder]
 * and answers "which memories look like this" by a brute-force cosine kNN over the `VISION_512`
 * partition of `vector_embedding`. Rebuildable from source frames; a real ANN can replace the scan
 * behind this same contract. Powers Recall's search-by-vibe leg.
 */
interface VisionVectorIndex {
    /** Embed [bitmap] and persist its 512-d vector for [id] (idempotent upsert by memory+space). */
    suspend fun index(
        id: MemoryId,
        bitmap: Bitmap,
    ): AppResult<Unit>

    /** k nearest neighbors to [bitmap] by cosine similarity over the vision space, closest first. */
    suspend fun query(
        bitmap: Bitmap,
        k: Int = VectorIndex.DEFAULT_K,
    ): AppResult<List<Neighbor>>

    suspend fun remove(id: MemoryId): AppResult<Unit>

    suspend fun size(): Long
}
