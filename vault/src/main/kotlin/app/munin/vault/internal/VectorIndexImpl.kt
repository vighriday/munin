package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.EmbeddingDao
import app.munin.core.database.entity.EmbeddingEntity
import app.munin.core.model.MemoryId
import app.munin.vault.Embedder
import app.munin.vault.Neighbor
import app.munin.vault.VectorIndex
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.sqrt

/**
 * Brute-force cosine-kNN [VectorIndex]. Embeds via the swappable
 * [Embedder], persists vectors as blobs, and answers queries by scanning all rows of the
 * matching dimensionality. Correct and rebuildable-from-source by construction; a real ANN
 * can replace the scan later behind this same interface. Vectors are stored normalized-as-is;
 * cosine is computed defensively (handles non-unit vectors).
 */
internal class VectorIndexImpl
    @Inject
    constructor(
        private val dao: EmbeddingDao,
        private val embedder: Embedder,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
    ) : VectorIndex {
        override suspend fun index(
            id: MemoryId,
            text: String,
        ): AppResult<Unit> =
            // embedder.embed is CPU-bound (and internally blocks on native inference once EmbeddingGemma
            // is provisioned) — run it off the caller's thread so index never blocks Main.
            withContext(dispatchers.default) {
                runCatching {
                    val vector = embedder.embed(text)
                    dao.upsert(
                        EmbeddingEntity(
                            memoryId = id.value,
                            dims = embedder.dims,
                            modelId = embedder.modelId,
                            vector = VectorCodec.encode(vector),
                            updatedAt = clock.now().toEpochMilli(),
                        ),
                    )
                }.fold(
                    onSuccess = { Unit.asSuccess() },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to index embedding", it)) },
                )
            }

        override suspend fun query(
            text: String,
            k: Int,
        ): AppResult<List<Neighbor>> =
            // Query embedding + the full-corpus cosine scan + sort are all CPU-bound and today run on
            // whatever thread Recall collects on (Main.immediate) — an ANR once the real model lands
            // Hop to Default; use a bounded partial selection instead of a full sort so
            // the scan cost is O(n·log k), not O(n·log n), as the corpus grows.
            withContext(dispatchers.default) {
                runCatching {
                    val q = embedder.embed(text)
                    val scored =
                        dao.allWithDims(embedder.dims)
                            .map { row -> Neighbor(MemoryId(row.memoryId), cosine(q, VectorCodec.decode(row.vector))) }
                    topK(scored, k)
                }.fold(
                    onSuccess = { it.asSuccess() },
                    onFailure = { AppResult.Failure(MuninError.Storage("failed to query vector index", it)) },
                )
            }

        /** Top-[k] by similarity without a full sort of the whole corpus (bounded working set). */
        private fun topK(
            neighbors: List<Neighbor>,
            k: Int,
        ): List<Neighbor> {
            if (k <= 0) return emptyList()
            if (neighbors.size <= k) return neighbors.sortedByDescending { it.similarity }
            // Partial selection: keep only the k best in a min-heap-like bounded list. For the small k
            // Recall uses this is cheaper and lower-allocation than sorting the entire corpus.
            val top = ArrayList<Neighbor>(k + 1)
            for (n in neighbors) {
                if (top.size < k) {
                    top.add(n)
                    if (top.size == k) top.sortByDescending { it.similarity }
                } else if (n.similarity > top.last().similarity) {
                    top[k - 1] = n
                    // Re-bubble the replaced slot up (k is small, this is cheap).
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

        override suspend fun remove(id: MemoryId): AppResult<Unit> =
            runCatching { dao.deleteById(id.value) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to remove embedding", it)) },
            )

        override suspend fun size(): Long = dao.count()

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
    }
