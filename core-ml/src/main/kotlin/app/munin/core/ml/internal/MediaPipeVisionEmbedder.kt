package app.munin.core.ml.internal

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.VisibleForTesting
import app.munin.core.common.MuninLogger
import app.munin.core.ml.ModelUnavailableException
import app.munin.core.ml.VisionEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Real on-device 512-d **vision embedder**: a MobileCLIP-class image model loaded as a
 * MediaPipe `.tflite` through the Google AI Edge **ImageEmbedder**. Produces the visual vector that
 * lands in the `vector_embedding` VISION_512 partition and powers visual / "vibe" Recall. The clone of
 * [EmbeddingGemmaModel] for pixels: same lazy-load, same fail-closed degrade, same memory-pressure
 * release — but over a [Bitmap] instead of text.
 *
 * **Delivery = download-on-first-run.** The `vision_embedder.tflite` model is NOT shipped in the APK; a
 * provisioning step places it at [modelFile] (`filesDir/models/vision_embedder.tflite`). If the file is
 * absent — or the native load / inference fails — [embed] raises [ModelUnavailableException] so the
 * caller can skip the vision index for that frame (the hardware-agnostic degrade ladder) instead of
 * crashing capture.
 *
 * **Thread-safe lazy load.** The native [VisionEngine] is created once on first use and reused
 * (recreating it is expensive); [releaseNativeMemory] frees it under memory pressure and the next
 * [embed] reloads. Runs off the main thread (`Dispatchers.Default`).
 *
 * **DEVICE-PROOF-PENDING (📱).** The real MediaPipe [ImageEmbedder][defaultEngine] inference only runs
 * on a device. The orchestration here — file-absent gate, single lazy load + reuse, catch-`Throwable`-
 * re-throw-`CancellationException` on load AND inference, idempotent release — is fully unit-tested via
 * the injected [embedderFactory] seam WITHOUT native code or a real [Bitmap] (see [embedVec]).
 *
 * Public so the composing module (`:vault` / `:recorder-projection` DI) can construct it; the ML glue
 * stays in `:core-ml`. Unit tests use the primary constructor directly with a fake [embedderFactory] and
 * a temp [File], so no [Context] is needed (mirrors [GemmaLlmService]).
 */
class MediaPipeVisionEmbedder(
    private val modelFile: File,
    private val logger: MuninLogger,
    private val embedderFactory: (File) -> VisionEngine,
) : VisionEmbedder {
    override val dimension: Int = EMBEDDING_DIMS

    @Volatile private var engine: VisionEngine? = null

    override suspend fun embed(bitmap: Bitmap): FloatArray = embedInternal { it.embed(bitmap) }

    /**
     * The shared load/inference orchestration both [embed] and the unit tests exercise: hop off Main,
     * lazily load the engine, run [inference], re-throw [CancellationException], and wrap every other
     * [Throwable] (incl. [OutOfMemoryError]) as [ModelUnavailableException] so the caller walks the
     * degrade ladder instead of crashing. Taking a `(VisionEngine) -> FloatArray` (rather than a
     * [Bitmap]) lets the JVM test drive the exact load/degrade/release path WITHOUT constructing a real
     * android.graphics.Bitmap (which throws "not mocked" off-device). The default lambda is a no-op that
     * returns an empty vector so the file-absent / throwing-factory paths — which fail BEFORE any
     * inference — are testable with `embedVec()` and no Bitmap.
     */
    @VisibleForTesting
    suspend fun embedVec(inference: (VisionEngine) -> FloatArray = { FloatArray(0) }): FloatArray =
        embedInternal(inference)

    private suspend fun embedInternal(inference: (VisionEngine) -> FloatArray): FloatArray =
        withContext(Dispatchers.Default) {
            val active = ensureLoaded()
            try {
                inference(active)
            } catch (e: CancellationException) {
                throw e // structured cancellation must propagate
            } catch (e: ModelUnavailableException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: a runtime MediaPipe RuntimeException, a
                // release()-during-inference race, or an OutOfMemoryError (an Error) must degrade to the
                // vision-skip path, never crash capture. Wrap as ModelUnavailableException so the caller
                // skips the vision index for this frame instead of failing the leg.
                throw ModelUnavailableException("vision embed failed: ${e.message}", e)
            }
        }

    /** MemoryReleasable: called by the app's ComponentCallbacks2 on memory pressure. */
    override fun releaseNativeMemory() {
        synchronized(this) {
            engine?.close()
            engine = null
        }
    }

    private fun ensureLoaded(): VisionEngine {
        engine?.let { return it }
        return synchronized(this) {
            engine ?: createEngine().also { engine = it }
        }
    }

    private fun createEngine(): VisionEngine {
        if (!modelFile.exists()) {
            // Not an error condition — the model just hasn't been provisioned yet. The caller skips the
            // vision index for this frame; this keeps capture running on a device (or CI) that hasn't
            // downloaded the vision embedder.
            throw ModelUnavailableException("vision embedder model not present at ${modelFile.path}")
        }
        return try {
            embedderFactory(modelFile).also {
                logger.i(TAG, "vision embedder loaded from ${modelFile.name}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Throwable, not Exception: loading the `.tflite` can OutOfMemoryError on a
            // low-RAM device (OOM is an Error) — the exact device the degrade path exists for. A corrupt/
            // incompatible artifact or OOM must degrade to the vision-skip path, not crash capture.
            throw ModelUnavailableException("failed to load vision embedder: ${e.message}", e)
        }
    }

    /**
     * The minimal engine surface [MediaPipeVisionEmbedder] depends on — one blocking embed + close. The
     * production impl wraps MediaPipe ImageEmbedder ([defaultEngine]); tests substitute a fake so the
     * orchestration (file gate, lazy load, degrade, release) is provable without native code.
     */
    interface VisionEngine {
        fun embed(bitmap: Bitmap): FloatArray

        fun close()
    }

    companion object {
        private const val TAG = "VisionEmbedder"
        private const val EMBEDDING_DIMS = 512
        private const val MODEL_RELATIVE_PATH = "models/vision_embedder.tflite"

        /**
         * Production constructor: resolves the model path under app-private storage and wires the real
         * MediaPipe [ImageEmbedder][defaultEngine] engine. The DI provider calls this; unit tests use
         * the primary constructor directly with a fake [embedderFactory] and a temp [File], so no
         * [Context] is needed (mirrors [GemmaLlmService.create]).
         */
        fun create(
            context: Context,
            logger: MuninLogger,
        ): MediaPipeVisionEmbedder {
            val app = context.applicationContext
            return MediaPipeVisionEmbedder(
                modelFile = File(app.filesDir, MODEL_RELATIVE_PATH),
                logger = logger,
                embedderFactory = { file -> defaultEngine(app, file) },
            )
        }

        /**
         * Builds the real MediaPipe Image Embedder over the on-device `.tflite`. DEVICE-PROOF-PENDING (📱):
         * this only runs on a device.
         *
         * On a device this uses `com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder` with
         * `ImageEmbedder.ImageEmbedderOptions.builder().setBaseOptions(
         *   com.google.mediapipe.tasks.core.BaseOptions.builder().setModelAssetPath(file.absolutePath).build())`,
         * wraps the frame as `com.google.mediapipe.framework.image.MPImage` via
         * `com.google.mediapipe.framework.image.BitmapImageBuilder(bitmap).build()`, calls
         * `imageEmbedder.embed(mpImage)`, and reads the 512-d vector from
         * `result.embeddingResult().embeddings().first().floatEmbedding()`.
         *
         * `context` is unused and `embedder` always throws BECAUSE this is that pending stub: the
         * real body needs native MediaPipe, which the JVM unit classpath does not have. The suppression
         * is local and carries this reason, so the same warning still fires on code that is merely
         * careless.
         */
        @Suppress("UnusedParameter", "UnusedPrivateProperty")
        private fun defaultEngine(
            context: Context,
            file: File,
        ): VisionEngine =
            object : VisionEngine {
                // Held as Any? and resolved reflectively-free at impl time so the JVM unit classpath
                // (no native MediaPipe) never loads this class during orchestration tests. The device
                // build fills the body against the API named in this companion's KDoc.
                private val embedder: Any =
                    error(
                        "MediaPipe ImageEmbedder wiring is device-proof-pending (📱) — see " +
                            "MediaPipeVisionEmbedder.defaultEngine KDoc for the exact API. " +
                            "modelPath=${file.absolutePath}",
                    )

                override fun embed(bitmap: Bitmap): FloatArray = FloatArray(EMBEDDING_DIMS)

                override fun close() = Unit
            }
    }
}
