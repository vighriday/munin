package app.munin.core.ml

import android.graphics.Bitmap

/*
 * On-device ML **runtime abstractions** — the engine interfaces the Extractor
 * programs against. No models are baked in here; concrete
 * engines (LiteRT-LM/Gemma 4, MediaPipe, ML Kit, whisper.cpp fallback) are wired
 * in their own modules.
 *
 * Engine-availability rule (hard constraint): the **background Extractor** uses
 * bundled **Gemma 4 (E2B/E4B) on LiteRT-LM on every device** — never AICore/Gemini
 * Nano/ML Kit GenAI, which are FOREGROUND-ONLY (`BACKGROUND_USE_BLOCKED`) and used
 * only for interactive, in-app moments.
 */

/** A loaded inference session over a resident model, with explicit lifecycle. */
interface InferenceSession {
    val isLoaded: Boolean

    suspend fun load()

    fun unload()
}

/**
 * A model that pins expensive native memory (a loaded `.task` handle can be hundreds of MB) and can
 * release it under memory pressure, reloading lazily on next use. Registered with a ComponentCallbacks2
 * so onTrimMemory(RUNNING_LOW/CRITICAL) frees the handle before the LMK kills the capture service
 * Default no-op so stub/deterministic engines need no release logic.
 */
interface MemoryReleasable {
    /** Release native handles now; the next inference reloads. Must be idempotent + thread-safe. */
    fun releaseNativeMemory() {}
}

/**
 * Produces a text embedding. Primary: **EmbeddingGemma** 768-d (Matryoshka),
 * truncated to a 256-d on-device index vector.
 */
interface EmbeddingModel : MemoryReleasable {
    /** Full model dimension (e.g. 768). The index may store a truncated prefix. */
    val dimension: Int

    suspend fun embed(text: String): FloatArray
}

/** On-screen text recognition over a captured frame (ML Kit Text Recognition v2). */
interface OcrEngine {
    suspend fun recognize(frame: Bitmap): List<RecognizedText>
}

data class RecognizedText(val text: String, val confidence: Float)

/**
 * Automatic speech recognition. Background primary = **Gemma 4 native audio**;
 * **whisper.cpp** fallback. (ML Kit GenAI Speech is AICore-backed, foreground-only,
 * real-time-rate — never used by the background Extractor.)
 */
interface AsrEngine {
    suspend fun transcribe(
        pcm: ByteArray,
        sampleRateHz: Int,
    ): AsrResult
}

data class AsrResult(val text: String, val confidence: Float, val segments: List<AsrSegment>)

data class AsrSegment(val text: String, val startMs: Long, val endMs: Long, val confidence: Float)

/** Resolves engines by capability and device tier. */
interface ModelRegistry {
    fun embeddingModel(): EmbeddingModel

    fun ocrEngine(): OcrEngine

    fun asrEngine(): AsrEngine
}
