package app.munin.vault.internal

import android.graphics.Bitmap
import androidx.annotation.VisibleForTesting
import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.VectorEmbeddingDao
import app.munin.core.database.entity.VectorEmbeddingEntity
import app.munin.core.database.entity.VectorSpace
import app.munin.core.ml.VisionEmbedder
import app.munin.core.model.MemoryId
import app.munin.vault.Neighbor
import app.munin.vault.VisionVectorIndex
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import kotlin.math.sqrt

/**
 * Brute-force cosine-kNN over the `VISION_512` partition of `vector_embedding`. Mirrors
 * [VectorIndexImpl] exactly — off-main scan, defensive cosine (0 on dim mismatch), bounded partial
 * selection — but keyed to one space and one embedder (the 512-d [VisionEmbedder]). The public
 * methods embed a [Bitmap]; the vector-level work is factored into [indexVec]/[queryVec] so the
 * ranking is JVM-testable without an Android Bitmap.
 */
internal class VisionVectorIndexImpl
    @Inject
    constructor(
        private val dao: VectorEmbeddingDao,
        private val embedder: VisionEmbedder,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
    ) : VisionVectorIndex {
        override suspend fun index(
            id: MemoryId,
            bitmap: Bitmap,
        ): AppResult<Unit> =
            withContext(dispatchers.default) {
                runCatching { embedder.embed(bitmap) }.fold(
                    onSuccess = { indexVec(id, it) },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to embed frame", it)) },
                )
            }

        /** Persist a pre-computed 512-d vector for [id] (the vector-level seam; also the test entry). */
        @VisibleForTesting
        suspend fun indexVec(
            id: MemoryId,
            vector: FloatArray,
        ): AppResult<Unit> =
            withContext(dispatchers.default) {
                runCatching {
                    dao.upsert(
                        VectorEmbeddingEntity(
                            id = UUID.randomUUID().toString(),
                            memoryObjectId = id.value,
                            space = VectorSpace.VISION_512,
                            dim = embedder.dimension,
                            vector = VectorCodec.encode(vector),
                            sourceSignalId = null,
                            extractorVersion = MODEL_ID,
                            updatedAt = clock.now().toEpochMilli(),
                        ),
                    )
                }.fold(
                    onSuccess = { Unit.asSuccess() },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to index vision embedding", it)) },
                )
            }

        override suspend fun query(
            bitmap: Bitmap,
            k: Int,
        ): AppResult<List<Neighbor>> =
            withContext(dispatchers.default) {
                runCatching { embedder.embed(bitmap) }.fold(
                    onSuccess = { queryVec(it, k) },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to embed query frame", it)) },
                )
            }

        /** kNN over a pre-computed 512-d query vector (the vector-level seam; also the test entry). */
        @VisibleForTesting
        suspend fun queryVec(
            q: FloatArray,
            k: Int,
        ): AppResult<List<Neighbor>> =
            withContext(dispatchers.default) {
                runCatching {
                    val scored =
                        dao.allBySpace(VectorSpace.VISION_512)
                            .map { row ->
                                Neighbor(MemoryId(row.memoryObjectId), cosine(q, VectorCodec.decode(row.vector)))
                            }
                    topK(scored, k)
                }.fold(
                    onSuccess = { it.asSuccess() },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to query vision index", it)) },
                )
            }

        override suspend fun remove(id: MemoryId): AppResult<Unit> =
            runCatching { dao.deleteByMemory(id.value) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to remove vision embedding", it)) },
            )

        override suspend fun size(): Long = dao.allBySpace(VectorSpace.VISION_512).size.toLong()

        /** Top-[k] by similarity without a full sort of the whole partition (bounded working set). */
        private fun topK(
            neighbors: List<Neighbor>,
            k: Int,
        ): List<Neighbor> {
            if (k <= 0) return emptyList()
            if (neighbors.size <= k) return neighbors.sortedByDescending { it.similarity }
            val top = ArrayList<Neighbor>(k + 1)
            for (n in neighbors) {
                if (top.size < k) {
                    top.add(n)
                    if (top.size == k) top.sortByDescending { it.similarity }
                } else if (n.similarity > top.last().similarity) {
                    top[k - 1] = n
                    var i = k - 1
                    while (i > 0 && top[i].similarity > top[i - 1].similarity) {
                        val tmp = top[i]
                        top[i] = top[i - 1]
                        top[i - 1] = tmp
                        i--
                    }
                }
            }
            return top
        }

        private fun cosine(
            a: FloatArray,
            b: FloatArray,
        ): Float {
            if (a.size != b.size) return 0f
            var dot = 0f
            var na = 0f
            var nb = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            val denom = sqrt(na) * sqrt(nb)
            return if (denom == 0f) 0f else (dot / denom)
        }

        companion object {
            private const val MODEL_ID = "mediapipe-vision-512@1"
        }
    }
