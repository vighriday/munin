package app.munin.core.model

import java.time.Instant

/**
 * Auditable origin of a single asserted field: which modality/model produced it,
 * where in the source it is anchored, and under what runner tier. Every extracted
 * or inferred field carries one (the provenance envelope).
 */
data class Provenance(
    val modality: Modality,
    // e.g. gemma-4-e4b-audio@… (primary background ASR) or whisper-small@1.4.0
    // (fallback). NB: ML Kit GenAI Speech / Gemini Nano are AICore-backed and
    // FOREGROUND-ONLY — never used by the background Extractor. null = deterministic parse.
    val modelId: String?,
    val runnerTier: RunnerTier,
    val evidenceSpan: EvidenceSpan?,
    val extractorVersion: String,
    val capturedAt: Instant,
    val sensitivity: SensitivityCategory = SensitivityCategory.NONE,
    // Why the privacy router ran this where it did, as reason code names. Empty for the rules.
    val routingReasons: List<String> = emptyList(),
)

/** Anchors an assertion to an exact offset so Recall can jump-to-moment. */
data class EvidenceSpan(
    val source: Modality,
    val startOffsetMs: Long? = null,
    val startCharIndex: Int? = null,
    val length: Int? = null,
)

/**
 * A value paired with its confidence, honesty state, provenance, and the
 * orthogonal user-[verified] flag — the atom of extraction.
 *
 * [value] is `null` for an honest absence, never a guess. [verified] is set by the
 * user correction/confirmation flow (independent of [Confidence.band]).
 */
data class Asserted<out T>(
    val value: T?,
    val confidence: Confidence,
    val signalState: SignalState,
    val provenance: Provenance,
    val verified: Boolean = false,
) {
    val band: ConfidenceBand get() = confidence.band
    val isPresent: Boolean get() = value != null
}
