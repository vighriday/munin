package app.munin.core.ml

import android.graphics.Bitmap

/**
 * On-device 512-d image embedder. Turns one sampled reel frame into a dense visual vector that
 * powers visual / "vibe" Recall over the `vector_embedding` VISION_512 partition. MobileCLIP-class model
 * run through the MediaPipe Image Embedder. Mirrors [EmbeddingModel]'s shape but takes a [Bitmap].
 *
 * `: MemoryReleasable` because the loaded native handle pins expensive memory; the app's
 * ComponentCallbacks2 frees it under pressure via [releaseNativeMemory] and the next
 * [embed] reloads lazily.
 */
interface VisionEmbedder : MemoryReleasable {
    /** The embedding dimension (512). The index stores the full vector for this space. */
    val dimension: Int

    /**
     * Embed one captured frame. The raw [Bitmap] is processed in-memory only and never persisted —
     * only the returned vector is stored (the zero-raw-frame invariant). Throws
     * [ModelUnavailableException] when the model is absent or inference fails, so the caller can skip
     * the vision index for that frame instead of crashing capture.
     */
    suspend fun embed(bitmap: Bitmap): FloatArray
}
