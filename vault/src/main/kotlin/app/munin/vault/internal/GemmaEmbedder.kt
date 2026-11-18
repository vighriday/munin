package app.munin.vault.internal

import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.ml.EmbeddingModel
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.vault.Embedder
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * The production [Embedder]: delegates to the on-device **EmbeddingGemma** ([EmbeddingModel] in
 * `:core-ml`) and **falls back to the deterministic [StubEmbedder]** whenever the model is
 * unavailable — exactly the fallback ladder `EmbeddingGemma → hashing/bag-of-words`.
 *
 * The model is download-on-first-run and only truly loads on a device, so until it is present +
 * proven, every call transparently degrades to the stub and the whole vector path keeps working
 * (never crashes, never blocks capture). Once the `.task` is provisioned + verified on-device, the
 * same binding starts returning real semantic vectors with no code change.
 *
 * Dimension: EmbeddingGemma emits 768-d; the on-device index vector is a **256-d Matryoshka prefix**
 * L2-renormalized so cosine similarity is well-defined. The stub already emits 256-d, so the
 * index dimension ([dims]) is stable across both rungs.
 */
@Singleton
internal class GemmaEmbedder
    @Inject
    constructor(
        private val model: EmbeddingModel,
        private val fallback: StubEmbedder,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) : Embedder {
        override val modelId: String = "embeddinggemma-256@1"
        override val dims: Int = INDEX_DIMS

        @Volatile private var degraded = false

        override fun embed(text: String): FloatArray =
            try {
                // The Embedder seam is synchronous (called on the Vault's IO path); the model API is
                // suspend. Bridge with runBlocking — acceptable because embedding runs off the main
                // thread in the deferred/ingest path, never on a UI dispatcher. Safe against a hung
                // native embed: model.embed now self-bounds with an internal
                // timeout and degrades to the fallback, so this runBlocking cannot pin the thread
                // indefinitely — the worst case is a bounded wait, then the bag-of-words rung.
                val full = runBlocking { model.embed(text) }
                if (degraded) {
                    degraded = false
                    logger.i(TAG, "EmbeddingGemma recovered — real embeddings resumed")
                    // Make recovery VISIBLE in the God View (the embedder was a silent
                    // ComponentType). HEALTHY = real semantic vectors are flowing again.
                    emit(HealthState.HEALTHY, "EmbeddingGemma active — real semantic embeddings")
                }
                truncateAndNormalize(full)
            } catch (e: Throwable) {
                // Catch Throwable, not just ModelUnavailableException: a raw runtime
                // MediaPipe RuntimeException, a close()-during-inference race, or an OutOfMemoryError (an
                // Error) must ALSO degrade to the deterministic embedder — otherwise the semantic leg
                // turns into a hard Storage failure on exactly the low-RAM devices the fallback exists
                // for. The model layer already wraps most of these as ModelUnavailableException; this is
                // the belt-and-suspenders net so nothing from the native path escapes as a crash.
                if (!degraded) {
                    degraded = true
                    logger.w(TAG, "EmbeddingGemma unavailable → bag-of-words fallback: ${e.message}")
                    // Degradation is no longer invisible: the God View shows DEGRADED so the user can
                    // see Recall is ranking by lexical overlap, not meaning, until the model lands.
                    emit(HealthState.DEGRADED, "EmbeddingGemma unavailable → bag-of-words fallback")
                }
                fallback.embed(text)
            }

        private fun emit(
            state: HealthState,
            message: String,
        ) = telemetry.lifecycle(
            component = ComponentType.ML_ENGINE,
            label = "embedder",
            state = state,
            now = clock.now(),
            message = message,
            attributes = mapOf("modelId" to modelId),
        )

        /** Matryoshka-truncate the 768-d vector to the 256-d index prefix and L2-renormalize. */
        private fun truncateAndNormalize(vector: FloatArray): FloatArray {
            val n = minOf(INDEX_DIMS, vector.size)
            val out = FloatArray(INDEX_DIMS)
            var sumSq = 0f
            for (i in 0 until n) {
                out[i] = vector[i]
                sumSq += vector[i] * vector[i]
            }
            val norm = sqrt(sumSq)
            if (norm > 0f) {
                for (i in 0 until n) out[i] = out[i] / norm
            }
            return out
        }

        private companion object {
            const val TAG = "GemmaEmbedder"
            const val INDEX_DIMS = 256
        }
    }
