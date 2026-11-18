package app.munin.core.ml.internal

import android.content.Context
import app.munin.core.common.MuninLogger
import app.munin.core.ml.EmbeddingModel
import app.munin.core.ml.ModelUnavailableException
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * Real on-device text embedder: **EmbeddingGemma** loaded as a MediaPipe `.task` (bundled LiteRT
 * model + tokenizer) via the Google AI Edge TextEmbedder (the sole background
 * text-embedding engine). Produces the semantic vector that replaces the deterministic bag-of-words
 * [app.munin.core.ml] stub.
 *
 * **Delivery = download-on-first-run.** The EmbeddingGemma `.task` (~hundreds of MB) is NOT shipped
 * in the APK; the [ModelManager]-equivalent places it at [modelFile] in app-private storage. If the
 * file is absent (or fails to load), [embed] raises [ModelUnavailableException] so the caller can walk
 * the fallback ladder (`EmbeddingGemma → hashing/bag-of-words fallback`) instead of crashing —
 * the vector path keeps working, degraded, until the model is present + proven on a real device.
 *
 * Thread-safe lazy load: the native [TextEmbedder] is created once on first use and reused; MediaPipe
 * handles tokenization + tensor prep inside `embed`. Not closed per-call (native handle is expensive
 * to recreate); [close] releases it under memory pressure.
 *
 * Public so the composing module (`:vault` DI) can construct it; the ML glue stays in `:core-ml`.
 */
class EmbeddingGemmaModel(
    context: Context,
    private val logger: MuninLogger,
    private val modelFileName: String = DEFAULT_MODEL_FILE,
) : EmbeddingModel {
    private val context: Context = context.applicationContext
    override val dimension: Int = EMBEDDING_DIMS

    @Volatile private var embedder: TextEmbedder? = null

    private val modelFile: File
        get() = File(context.filesDir, "$MODELS_DIR/$modelFileName")

    override suspend fun embed(text: String): FloatArray {
        val engine = ensureLoaded()
        val embedding =
            try {
                // Bound the blocking native embed: a hung/very-slow inference on a
                // thermally-throttled device would otherwise pin the calling coroutine indefinitely.
                // runInterruptible delivers the timeout as a thread interrupt; on timeout we degrade to
                // the fallback embedder rather than stall the ingestion leg.
                withTimeout(EMBED_TIMEOUT_MS) {
                    runInterruptible(Dispatchers.IO) {
                        engine.embed(text).embeddingResult().embeddings().firstOrNull()
                    }
                } ?: throw ModelUnavailableException("TextEmbedder returned no embedding")
            } catch (e: CancellationException) {
                // A real (non-timeout) cancellation must propagate; a timeout degrades to the fallback.
                if (e is TimeoutCancellationException) {
                    throw ModelUnavailableException("EmbeddingGemma inference timed out after ${EMBED_TIMEOUT_MS}ms", e)
                }
                throw e
            } catch (e: ModelUnavailableException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: a runtime MediaPipe RuntimeException, a
                // close()-during-inference race, or an OutOfMemoryError (an Error) must degrade to the
                // fallback embedder, never crash capture. Wrap as ModelUnavailableException so the
                // caller walks the ladder (EmbeddingGemma → bag-of-words) instead of failing the leg.
                throw ModelUnavailableException("EmbeddingGemma inference failed: ${e.message}", e)
            }
        // Float (not quantized) embedding — the raw 768-d EmbeddingGemma vector; the index may
        // Matryoshka-truncate to 256-d downstream, but the model surfaces the full vector.
        return embedding.floatEmbedding()
    }

    /** Release the native handle (memory pressure / shutdown). Next [embed] reloads lazily. */
    fun close() {
        synchronized(this) {
            embedder?.close()
            embedder = null
        }
    }

    /** MemoryReleasable: called by the app's ComponentCallbacks2 on memory pressure. */
    override fun releaseNativeMemory() = close()

    private fun ensureLoaded(): TextEmbedder {
        embedder?.let { return it }
        return synchronized(this) {
            embedder ?: createEmbedder().also { embedder = it }
        }
    }

    private fun createEmbedder(): TextEmbedder {
        val file = modelFile
        if (!file.exists()) {
            // Not an error condition — the model just hasn't been provisioned yet. The caller
            // falls back to the deterministic embedder; this keeps the app running on a device
            // (or CI) that hasn't downloaded EmbeddingGemma.
            throw ModelUnavailableException("EmbeddingGemma model not present at ${file.path}")
        }
        return try {
            val base = BaseOptions.builder().setModelAssetPath(file.absolutePath).build()
            val options =
                TextEmbedder.TextEmbedderOptions.builder()
                    .setBaseOptions(base)
                    .setQuantize(false)
                    .build()
            TextEmbedder.createFromOptions(context, options).also {
                logger.i(TAG, "EmbeddingGemma loaded from ${file.name}")
            }
        } catch (e: Throwable) {
            // Throwable, not Exception: loading a ~hundreds-of-MB model can OutOfMemoryError
            // on a low-RAM device (OOM is an Error) — the exact device the fallback exists for. A corrupt/
            // incompatible artifact or OOM must degrade to the bag-of-words fallback, not crash capture.
            throw ModelUnavailableException("failed to load EmbeddingGemma: ${e.message}", e)
        }
    }

    private companion object {
        const val TAG = "EmbeddingGemma"
        const val EMBEDDING_DIMS = 768
        const val MODELS_DIR = "models"
        const val DEFAULT_MODEL_FILE = "embeddinggemma.task"

        /** Upper bound on a single native embed. A text embedding is sub-second when healthy; anything
         *  past this is a stuck/throttled call to abort so the ingestion leg degrades, not hangs. */
        const val EMBED_TIMEOUT_MS = 8_000L
    }
}
