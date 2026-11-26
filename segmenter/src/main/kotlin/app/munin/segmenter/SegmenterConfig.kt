package app.munin.segmenter

/**
 * Tunables for the reel state machine. Extracted so the thresholds
 * that decide "was this a real reel view?" are explicit, documented, and overridable in
 * tests — never magic numbers buried in the loop.
 */
data class SegmenterConfig(
    /** A reel must hold at least this much watch time before it counts as entered —
     *  guards against minting a span for a reel merely flicked past. */
    val enterStabilityMs: Long = 350,
    /** A dwell shorter than this is treated as a skip (no meaningful attention). */
    val skipMaxDwellMs: Long = 1_000,
    /** Upper bound of the "brief" dwell bucket. */
    val briefMaxDwellMs: Long = 4_000,
    /** Upper bound of the "engaged" bucket; above it is "deep". */
    val engagedMaxDwellMs: Long = 15_000,
    /** A scroll faster than this (px/s) reads as a disinterested fast-flick exit. */
    val fastFlickVelocity: Float = 2_500f,
    /** A reel that leaves the screen and comes back within this long resumes the same viewing; later
     *  than this it is a new viewing. Matches the capture session's 30 s gap. */
    val resumeWindowMs: Long = 30_000,
    /** When the player shows no position, the clock stops after this long with no event at all (no
     *  reading, no scroll): there is no other way to tell a pause from watching. */
    val idleStopMs: Long = 180_000,
    /** When the player shows its position, the clock stops once that position has not moved for this
     *  long. The position moves every second while playing; the rest is margin for event delivery. */
    val progressStallMs: Long = 3_000,
) {
    init {
        require(enterStabilityMs >= 0) { "enterStabilityMs must be >= 0" }
        require(skipMaxDwellMs < briefMaxDwellMs) { "dwell buckets must be increasing" }
        require(briefMaxDwellMs < engagedMaxDwellMs) { "dwell buckets must be increasing" }
        require(resumeWindowMs >= 0 && idleStopMs > 0 && progressStallMs > 0) { "clock limits must be positive" }
    }

    companion object {
        val DEFAULT = SegmenterConfig()
    }
}
