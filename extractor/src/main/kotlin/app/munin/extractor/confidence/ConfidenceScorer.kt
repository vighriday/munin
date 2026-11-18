package app.munin.extractor.confidence

import app.munin.core.model.Confidence
import app.munin.core.model.ConfidenceBand
import app.munin.extractor.guard.CitationVerifier
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.ModalityCandidate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cross-modal confidence contract: fuses per-modality candidates via **noisy-OR**
 * (a concept seen across modalities scores higher), bands onto the canonical ladder, and verifies a
 * value is grounded in the source evidence.
 *
 * **NOT YET WIRED.** This engine + [CrossModalFusion] are implemented and unit-
 * tested, but nothing in the live extraction path calls them today: [app.munin.extractor.internal.ExtractorImpl]
 * does not build per-modality [ModalityCandidate]s, so each field's confidence is currently a
 * per-extractor constant (see e.g. [app.munin.extractor.typed.ProductExtractor]), NOT a fused
 * cross-modal score. Do not rely on this to have gated a HIGH band. Integrating it (have the typed
 * extractors emit candidates and route them through [fuse]) is the follow-on that makes the
 * "precision >= 0.90 at HIGH confidence" invariant real rather than aspirational.
 */
interface ConfidenceScorer {
    fun fuse(candidates: List<ModalityCandidate>): Confidence

    fun band(confidence: Confidence): ConfidenceBand

    fun verifyCitation(
        value: String,
        sources: FusedSignals,
    ): Boolean
}

@Singleton
class NoisyOrConfidenceScorer
    @Inject
    constructor() : ConfidenceScorer {
        override fun fuse(candidates: List<ModalityCandidate>): Confidence {
            if (candidates.isEmpty()) return Confidence.ZERO
            // noisy-OR: P(true) = 1 - Π_i (1 - p_i), where p_i = modalityConfidence * weight.
            // A concept supported by multiple modalities accumulates toward 1 → agreement boost.
            var complementProduct = 1.0
            for (candidate in candidates) {
                val p = (candidate.modalityConfidence * candidate.weight).toDouble().coerceIn(0.0, 1.0)
                complementProduct *= (1.0 - p)
            }
            val fused = (1.0 - complementProduct).coerceIn(0.0, 1.0)
            return Confidence(fused.toFloat())
        }

        override fun band(confidence: Confidence): ConfidenceBand = confidence.band

        override fun verifyCitation(
            value: String,
            sources: FusedSignals,
        ): Boolean = CitationVerifier.isGrounded(value, sources.sourceText)
    }
