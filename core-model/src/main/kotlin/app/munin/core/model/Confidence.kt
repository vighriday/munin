package app.munin.core.model

/**
 * Calibrated per-field probability in `[0,1]`, banded onto the canonical ladder.
 * This is the single source of truth for the confidence ladder in code.
 *
 * The band gates persistence and display:
 * - [ConfidenceBand.HIGH] `>= 0.85` — asserted as fact.
 * - [ConfidenceBand.MEDIUM] `0.60–0.85` — shown soft ("looks like…").
 * - [ConfidenceBand.LOW] `0.40–0.60` — quarantined: persisted in a shadow field,
 *   hidden from primary UI, available to review + reprocessing, never asserted.
 * - [ConfidenceBand.SUPPRESSED] `< 0.40` — dropped: not persisted as a value.
 *
 * User-verification is a SEPARATE, orthogonal axis (see [Asserted.verified]) — a
 * field can be verified at any band.
 */
@JvmInline
value class Confidence(val value: Float) {
    init {
        require(value in 0f..1f) { "Confidence must be in [0,1], was $value" }
    }

    val band: ConfidenceBand
        get() =
            when {
                value >= HIGH_THRESHOLD -> ConfidenceBand.HIGH
                value >= MEDIUM_THRESHOLD -> ConfidenceBand.MEDIUM
                value >= LOW_THRESHOLD -> ConfidenceBand.LOW
                else -> ConfidenceBand.SUPPRESSED
            }

    companion object {
        const val HIGH_THRESHOLD = 0.85f
        const val MEDIUM_THRESHOLD = 0.60f
        const val LOW_THRESHOLD = 0.40f

        val CERTAIN = Confidence(1f)
        val ZERO = Confidence(0f)
    }
}

/** The four-rung ladder that gates assertion, soft-display, quarantine, and drop. */
enum class ConfidenceBand { HIGH, MEDIUM, LOW, SUPPRESSED }
