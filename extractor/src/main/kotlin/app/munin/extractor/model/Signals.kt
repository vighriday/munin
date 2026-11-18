package app.munin.extractor.model

import app.munin.core.model.EvidenceSpan
import app.munin.core.model.Modality

/** A substring located within a source text, with its character offsets (provenance). */
data class TextSpan(val text: String, val start: Int, val end: Int)

/** On-screen text recognized by OCR, offset-indexed so fields can be grounded to it. */
data class OcrText(
    val text: String,
    val startOffset: Int,
    val confidence: Float,
    val frameTimestampMs: Long? = null,
)

data class TranscriptSegment(val text: String, val startMs: Long, val endMs: Long, val confidence: Float)

data class Transcript(val text: String, val segments: List<TranscriptSegment>, val confidence: Float)

data class VisionLabels(
    val objects: List<String>,
    val scene: String? = null,
    val logos: List<String> = emptyList(),
    val dominantColors: List<Int> = emptyList(),
)

/** All per-modality evidence for one item — the input to fusion + typed extraction. */
data class FusedSignals(
    val ocr: List<OcrText> = emptyList(),
    val asr: Transcript? = null,
    val caption: String? = null,
    val vision: VisionLabels? = null,
) {
    /** Concatenated source text across modalities — the corpus the guard verifies against. */
    val sourceText: String
        get() =
            buildList {
                ocr.forEach { add(it.text) }
                asr?.let { add(it.text) }
                caption?.let { add(it) }
                vision?.let { v ->
                    addAll(v.objects)
                    v.scene?.let(::add)
                    addAll(v.logos)
                }
            }.joinToString(separator = " \n ")
}

/** A candidate value for a concept, as seen by one modality — fused via noisy-OR. */
data class ModalityCandidate(
    val value: String,
    val modality: Modality,
    val modalityConfidence: Float,
    val weight: Float,
    val evidence: EvidenceSpan? = null,
)
