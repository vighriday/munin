package app.munin.segmenter

/**
 * Tunables for the reel state machine. Extracted so the thresholds
 * that decide "was this a real reel view?" are explicit, documented, and overridable in
 * tests — never magic numbers buried in the loop.
 */
data class SegmenterConfig(
    /** Content must stay stable at least this long before a reel-enter is confirmed —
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
    /** Debounce: scrolls within this window of a reel-enter don't immediately close it
     *  (absorbs jitter / accidental micro-scrolls right after landing). */
    val exitDebounceMs: Long = 150,
) {
    init {
        require(enterStabilityMs >= 0) { "enterStabilityMs must be >= 0" }
        require(skipMaxDwellMs < briefMaxDwellMs) { "dwell buckets must be increasing" }
        require(briefMaxDwellMs < engagedMaxDwellMs) { "dwell buckets must be increasing" }
    }

    companion object {
        val DEFAULT = SegmenterConfig()
    }
}
