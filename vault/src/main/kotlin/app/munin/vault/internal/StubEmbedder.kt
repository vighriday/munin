package app.munin.vault.internal

import app.munin.vault.Embedder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * A deterministic, dependency-free stand-in for the real on-device embedder (EmbeddingGemma).
 * It hashes tokens into a fixed-dimension bag-of-words vector and L2-normalizes — so it is
 * NOT semantic, but it is stable and gives non-trivial cosine similarity (texts sharing words
 * score higher), which is exactly enough to build + test the whole vector path before the
 * model is wired. Swapped out by binding a real [Embedder] in DI.
 */
@Singleton
internal class StubEmbedder
    @Inject
    constructor() : Embedder {
        override val modelId: String = "stub-bow@1"
        override val dims: Int = DIMS

        override fun embed(text: String): FloatArray {
            val vec = FloatArray(DIMS)
            val tokens = text.lowercase().split(NON_WORD).filter { it.isNotBlank() }
            for (token in tokens) {
                val bucket = (token.hashCode().mod(DIMS))
                vec[bucket] += 1f
            }
            val norm = sqrt(vec.fold(0f) { acc, v -> acc + v * v })
            if (norm > 0f) {
                for (i in vec.indices) vec[i] = vec[i] / norm
            }
            return vec
        }

        private companion object {
            const val DIMS = 256
            val NON_WORD = Regex("[^\\p{L}\\p{Nd}]+")
        }
    }
