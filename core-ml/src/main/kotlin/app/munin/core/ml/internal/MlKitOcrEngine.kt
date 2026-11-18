package app.munin.core.ml.internal

import android.graphics.Bitmap
import androidx.annotation.VisibleForTesting
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninLogger
import app.munin.core.ml.OcrEngine
import app.munin.core.ml.RecognizedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * ML Kit Text Recognition v2 over a captured frame. The concrete [OcrEngine] for the pixel
 * tier: it turns one sampled reel frame into the OCR lines that become `media_signal` rows — the raw
 * frame is never persisted.
 *
 * **Hardware-agnostic degrade ladder.** Any [Throwable] from the recognizer — a MediaPipe/ML Kit
 * RuntimeException, a corrupt frame, or an [OutOfMemoryError] on a low-RAM device (OOM is an Error, not
 * an Exception) — degrades to an empty list so capture is marked text-only and never crashes. Structured
 * cancellation ([CancellationException]) is re-thrown, never swallowed. Same catch-`Throwable`-re-throw-
 * `CancellationException` discipline as [EmbeddingGemmaModel] / [GemmaLlmService].
 *
 * **Off the main thread.** Recognition runs on `dispatchers.default`; the MediaProjection callback that
 * invokes this must never block Main.
 *
 * **DEVICE-PROOF-PENDING (📱) + dependency intentionally removed.** The ML Kit Text Recognition
 * dependency is NOT on the classpath: it injects android.permission.INTERNET + Google's Clearcut/CCT
 * telemetry transport, breaking the zero-egress invariant. This stub
 * therefore returns an empty list unconditionally. When the pixel tier is built, re-add OCR with egress
 * fully blocked (offline engine, or manifest INTERNET-strip + deny-all network_security_config). The
 * orchestration around it (dispatcher hop, degrade-on-Throwable, cancellation propagation) is fully
 * unit-tested via the injected [recognizer] seam without constructing an android.graphics.Bitmap.
 */
class MlKitOcrEngine(
    private val dispatchers: DispatcherProvider,
    private val logger: MuninLogger,
    private val recognizer: (Bitmap) -> List<RecognizedText> = ::mlKitRecognize,
) : OcrEngine {
    override suspend fun recognize(frame: Bitmap): List<RecognizedText> = runRecognizer { recognizer(frame) }

    /**
     * The shared orchestration both [recognize] and the unit tests exercise: hop to
     * `dispatchers.default`, run [provide], re-throw [CancellationException], and degrade every other
     * [Throwable] to an empty list. Taking a `() -> List<RecognizedText>` (rather than a [Bitmap]) lets
     * the JVM test drive the exact degrade/cancellation path without touching android.graphics.Bitmap.
     */
    @VisibleForTesting
    suspend fun runRecognizer(provide: () -> List<RecognizedText>): List<RecognizedText> =
        withContext(dispatchers.default) {
            try {
                provide()
            } catch (e: CancellationException) {
                throw e // structured cancellation must propagate
            } catch (e: Throwable) {
                // Throwable, not Exception: OCR over a decoded frame can OutOfMemoryError on
                // a low-RAM device (OOM is an Error) — the exact device the degrade ladder exists for. Any
                // failure → empty list → the span is marked text-only; capture never crashes on OCR.
                logger.w(TAG, "OCR degraded to empty (frame unreadable / OOM): ${e.message}")
                emptyList()
            }
        }

    private companion object {
        const val TAG = "MlKitOcrEngine"
    }
}

/**
 * The real ML Kit call, isolated so [MlKitOcrEngine]'s orchestration is testable without native code.
 *
 * **DEVICE-PROOF-PENDING (📱).** On a device this uses
 * `com.google.mlkit.vision.text.TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)` over
 * `com.google.mlkit.vision.text.InputImage.fromBitmap(frame, 0)`, awaits `recognizer.process(image)`
 * (e.g. via `com.google.android.gms.tasks.Tasks.await`), and maps each recognized `Text.Line` to a
 * [RecognizedText]`(line.text, confidence = line.confidence)`. Returns an empty list as a placeholder
 * until exercised on hardware.
 */
private fun mlKitRecognize(
    @Suppress("UNUSED_PARAMETER") frame: Bitmap,
): List<RecognizedText> = emptyList()
