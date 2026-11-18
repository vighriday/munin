package app.munin.segmenter

import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns a closed segment's raw signals into an explainable [AttentionSignals] score
 * Deterministic and monotonic in dwell: more dwell never lowers
 * the score, all else equal. The score is a transparent weighted sum, not a black box —
 * every term is a named, bounded contribution so a reviewer can see *why* a reel scored
 * what it did.
 */
@Singleton
class AttentionScorer
    @Inject
    constructor(
        private val config: SegmenterConfig = SegmenterConfig.DEFAULT,
    ) {
        fun score(
            dwellMs: Long,
            loopCount: Int,
            wasReplayed: Boolean,
            interacted: Boolean,
            exitVelocity: Float,
            deviceStillness: Float,
        ): AttentionSignals {
            val bucket = bucketOf(dwellMs)
            val dwellTerm = W_DWELL * dwellFraction(dwellMs)
            val loopTerm = W_LOOP * (if (wasReplayed) 1f else 0f) * loopWeight(loopCount)
            val interactTerm = W_INTERACT * (if (interacted) 1f else 0f)
            val stillnessTerm = W_STILLNESS * deviceStillness.coerceIn(0f, 1f)
            // Fast flick away = disinterest → a small penalty proportional to how fast.
            val flickPenalty = W_FLICK * flickFraction(exitVelocity)

            val raw = dwellTerm + loopTerm + interactTerm + stillnessTerm - flickPenalty
            return AttentionSignals(
                dwellBucket = bucket,
                wasReplayed = wasReplayed,
                interacted = interacted,
                deviceStillness = deviceStillness.coerceIn(0f, 1f),
                exitVelocity = exitVelocity,
                score = raw.coerceIn(0f, 1f),
            )
        }

        fun bucketOf(dwellMs: Long): DwellBucket =
            when {
                dwellMs <= config.skipMaxDwellMs -> DwellBucket.SKIPPED
                dwellMs <= config.briefMaxDwellMs -> DwellBucket.BRIEF
                dwellMs <= config.engagedMaxDwellMs -> DwellBucket.ENGAGED
                else -> DwellBucket.DEEP
            }

        /** Saturating dwell contribution: 0 at 0ms, →1 as dwell approaches the "deep" threshold. */
        private fun dwellFraction(dwellMs: Long): Float =
            (dwellMs.toFloat() / config.engagedMaxDwellMs.toFloat()).coerceIn(0f, 1f)

        private fun loopWeight(loopCount: Int): Float =
            when {
                loopCount <= 0 -> 0f
                loopCount == 1 -> 0.6f
                else -> 1f
            }

        private fun flickFraction(exitVelocity: Float): Float =
            (exitVelocity / (config.fastFlickVelocity * FLICK_SATURATION)).coerceIn(0f, 1f)

        private companion object {
            // Weights sum (before the flick penalty) to 1.0 so a fully-engaged reel can reach 1.0.
            const val W_DWELL = 0.45f
            const val W_LOOP = 0.20f
            const val W_INTERACT = 0.20f
            const val W_STILLNESS = 0.15f
            const val W_FLICK = 0.15f

            /** Velocity at 2× the fast-flick threshold saturates the penalty. */
            const val FLICK_SATURATION = 2f
        }
    }
