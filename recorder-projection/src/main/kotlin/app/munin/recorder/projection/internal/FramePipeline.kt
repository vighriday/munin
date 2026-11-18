package app.munin.recorder.projection.internal

import android.graphics.Bitmap
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.database.dao.MediaSignalDao
import app.munin.core.database.entity.MediaSignalEntity
import app.munin.core.ml.OcrEngine
import app.munin.core.model.MemoryId
import app.munin.recorder.NodeField
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import app.munin.recorder.internal.SensitiveSurfaceGuard
import app.munin.vault.VisionVectorIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.util.UUID

/** The result of running one sampled frame through the pipeline. */
sealed interface FrameOutcome {
    /** The surface was not a clean Reels/Shorts player (or was sensitive) — dropped before any ML. */
    data object GatedOut : FrameOutcome

    /** A DRM-blanked / secure surface — no vision, no garbage tags. */
    data object VisionUnavailable : FrameOutcome

    /** OCR + vision ran; only derived rows were persisted. */
    data class Processed(
        val ocrCount: Int,
        val hadVision: Boolean,
    ) : FrameOutcome
}

/**
 * A captured frame reduced to what the pure pipeline needs — NEVER the raw Android `Image`. The raw
 * `Bitmap` is pulled lazily via [bitmapProvider], used transiently for ML, and never stored/logged/
 * returned. [fields] are the a11y nodes harvested concurrently for the SAME instant, so the pipeline
 * can run the fail-closed surface gate over them before any ML.
 */
class SampledFrame(
    val memoryId: MemoryId,
    val fields: List<NodeField>,
    val luma: IntArray,
    val bitmapProvider: () -> Bitmap,
)

/**
 * The invariant-critical orchestration: gate → DRM test → OCR → vision embed → persist
 * DERIVED ONLY. The raw frame is used transiently and never persisted, logged, or returned. Deny is
 * the default — a non-`REEL_PLAYER` or sensitive surface short-circuits BEFORE any ML runs. Degrades
 * on any `Throwable` from OCR/vision (re-throwing `CancellationException`) rather than crashing capture.
 */
class FramePipeline(
    private val ocr: OcrEngine,
    private val visionIndex: VisionVectorIndex,
    private val mediaSignalDao: MediaSignalDao,
    private val dispatchers: DispatcherProvider,
    private val clock: MuninClock,
    private val logger: MuninLogger,
) {
    suspend fun process(frame: SampledFrame): FrameOutcome =
        withContext(dispatchers.default) {
            // 1. Fail-closed gate — the SAME classifier + sensitive guard the a11y path uses. Deny default.
            if (SurfaceClassifier.classify(frame.fields) != Surface.REEL_PLAYER) {
                return@withContext FrameOutcome.GatedOut
            }
            if (SensitiveSurfaceGuard.isSensitive(frame.fields)) return@withContext FrameOutcome.GatedOut

            // 2. DRM / secure-surface test — never emit garbage from a blanked surface.
            if (SecureSurfaceDetector.isSecureOrBlank(frame.luma)) return@withContext FrameOutcome.VisionUnavailable

            val now = clock.now().toEpochMilli()

            // 3. OCR (degrade to empty on any Throwable; CancellationException re-thrown).
            val ocrLines =
                try {
                    ocr.recognize(frame.bitmapProvider())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.w(TAG, "OCR degraded to empty (unreadable / OOM): ${e.message}")
                    emptyList()
                }
            if (ocrLines.isNotEmpty()) {
                // Persisting the derived OCR rows must also degrade (not crash capture) on a DB/disk
                // failure — same discipline as the ML calls.
                try {
                    mediaSignalDao.insertAll(
                        ocrLines.map { line ->
                            MediaSignalEntity(
                                id = UUID.randomUUID().toString(),
                                memoryObjectId = frame.memoryId.value,
                                modality = "TEXTUAL",
                                signalType = "ocr_line",
                                valueText = line.text,
                                valueNum = null,
                                valueJson = null,
                                refEntityId = null,
                                tsStartMs = null,
                                tsEndMs = null,
                                provConfidence = line.confidence.toDouble(),
                                provExtractorVersion = OCR_VERSION,
                                provCapturedAt = now,
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.w(TAG, "persisting OCR signals degraded: ${e.message}")
                }
            }

            // 4. Vision embed + persist via the vault index (degrade — skip on any Throwable).
            val hadVision =
                try {
                    visionIndex.index(frame.memoryId, frame.bitmapProvider())
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.w(TAG, "vision embed degraded: ${e.message}")
                    false
                }

            // 5. The raw frame is discarded implicitly — no reference is retained. Derived rows only.
            FrameOutcome.Processed(ocrCount = ocrLines.size, hadVision = hadVision)
        }

    companion object {
        private const val TAG = "FramePipeline"
        private const val OCR_VERSION = "mlkit-ocr@1"
    }
}
