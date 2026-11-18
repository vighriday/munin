package app.munin.extractor.fusion

import app.munin.core.model.Modality
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.ModalityCandidate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds per-concept [ModalityCandidate]s from the raw modality signals so the confidence scorer can
 * fuse them. Cross-modal agreement: a concept present in ≥ 2 modalities yields
 * multiple candidates → higher noisy-OR confidence than a single-modality concept.
 *
 * **NOT YET WIRED** — implemented + unit-tested, but no live extraction path
 * calls it; see [app.munin.extractor.confidence.ConfidenceScorer] for the integration follow-on.
 */
@Singleton
class CrossModalFusion
    @Inject
    constructor() {
        /** One [ModalityCandidate] per modality whose text supports [value]. */
        fun candidatesFor(
            value: String,
            signals: FusedSignals,
        ): List<ModalityCandidate> {
            val candidates = mutableListOf<ModalityCandidate>()

            signals.caption?.let { caption ->
                if (contains(caption, value)) {
                    candidates += ModalityCandidate(value, Modality.CAPTION, CONF_CAPTION, WEIGHT_CAPTION)
                }
            }
            signals.ocr.firstOrNull { contains(it.text, value) }?.let { ocr ->
                candidates += ModalityCandidate(value, Modality.OCR, ocr.confidence, WEIGHT_OCR)
            }
            signals.asr?.let { asr ->
                if (contains(asr.text, value)) {
                    candidates += ModalityCandidate(value, Modality.ASR, asr.confidence, WEIGHT_ASR)
                }
            }
            signals.vision?.let { vision ->
                val visionText = vision.objects + vision.logos + listOfNotNull(vision.scene)
                if (visionText.any { contains(it, value) }) {
                    candidates += ModalityCandidate(value, Modality.VISION, CONF_VISION, WEIGHT_VISION)
                }
            }
            return candidates
        }

        private fun contains(
            haystack: String,
            needle: String,
        ): Boolean = haystack.contains(needle, ignoreCase = true)

        private companion object {
            const val CONF_CAPTION = 0.9f
            const val CONF_VISION = 0.7f
            const val WEIGHT_CAPTION = 0.9f
            const val WEIGHT_OCR = 0.85f
            const val WEIGHT_ASR = 0.8f
            const val WEIGHT_VISION = 0.7f
        }
    }
