package app.munin.core.ai.ondevice

import app.munin.core.routing.DetectedLanguage
import app.munin.core.routing.EngineAvailability
import com.google.firebase.ai.ondevice.interop.GenerativeModel

/**
 * One engine in Firebase AI Logic's on-device slot: the SDK's own model interface, plus what the bridge
 * needs to choose between engines.
 */
internal interface SlotEngine : GenerativeModel {
    val kind: EngineKind

    /** The most images one request to this engine may carry. */
    val maxImages: Int

    /** This engine's state right now. Never throws, except to propagate cancellation. */
    suspend fun availability(): EngineAvailability

    /** The id provenance records for this engine's output. */
    suspend fun modelId(): String

    /** What a failure from this engine means for the request. */
    fun classify(failure: Throwable): AttemptOutcome = AttemptOutcome.FAILED

    /** Called when [classify] reports [AttemptOutcome.QUOTA_EXHAUSTED]. */
    fun onQuotaExhausted() = Unit
}

/** What selection needs to know about one engine. */
internal data class EngineCandidate(
    val kind: EngineKind,
    val availability: EngineAvailability,
    val maxImages: Int,
)

/**
 * Puts the engines that can serve a request in the order to try them:
 *  - Gemini Nano needs the app in the foreground, and comes first for the languages it is validated for.
 *    Its configurations are tried best first: Nano 4 Full, Nano 4 Fast, then the stable model.
 *  - For any other language Gemma comes first, and Nano remains as a best effort.
 *  - A MediaPipe Gemma model the user installed by hand is used only when no LiteRT-LM model is ready.
 *
 * An empty list means no engine can serve the request now.
 */
internal object EngineSelector {
    fun order(
        candidates: List<EngineCandidate>,
        foreground: Boolean,
        language: DetectedLanguage?,
        imageCount: Int,
    ): List<EngineKind> {
        fun usable(kind: EngineKind): EngineKind? =
            candidates
                .firstOrNull { it.kind == kind }
                ?.takeIf { it.availability.usable && imageCount <= it.maxImages }
                ?.kind

        val nano = if (foreground) NANO_ORDER.mapNotNull(::usable) else emptyList()
        val gemma = listOfNotNull(usable(EngineKind.GEMMA_LITERTLM) ?: usable(EngineKind.GEMMA_MEDIAPIPE))
        val nanoFirst = language?.nanoValidated != false || gemma.isEmpty()
        return if (nanoFirst) nano + gemma else gemma + nano
    }

    private val NANO_ORDER =
        listOf(EngineKind.NANO_PREVIEW_FULL, EngineKind.NANO_PREVIEW_FAST, EngineKind.NANO_STABLE)
}
