package app.munin.extractor.fusion

import app.munin.core.model.Modality
import app.munin.extractor.confidence.NoisyOrConfidenceScorer
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.OcrText
import app.munin.extractor.model.Transcript
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CrossModalFusionTest {
    private val fusion = CrossModalFusion()
    private val scorer = NoisyOrConfidenceScorer()

    @Test
    fun `concept in one modality yields one candidate`() {
        val signals = FusedSignals(caption = "best pasta recipe")
        val candidates = fusion.candidatesFor("pasta", signals)
        assertThat(candidates).hasSize(1)
        assertThat(candidates.single().modality).isEqualTo(Modality.CAPTION)
    }

    @Test
    fun `concept across modalities yields multiple candidates and higher fused confidence`() {
        val single = FusedSignals(caption = "pasta night")
        val multi =
            FusedSignals(
                caption = "pasta night",
                ocr = listOf(OcrText("PASTA", startOffset = 0, confidence = 0.9f)),
                asr = Transcript("today we make pasta", emptyList(), confidence = 0.85f),
            )

        val singleConf = scorer.fuse(fusion.candidatesFor("pasta", single)).value
        val multiCandidates = fusion.candidatesFor("pasta", multi)
        val multiConf = scorer.fuse(multiCandidates).value

        assertThat(multiCandidates).hasSize(3)
        assertThat(multiConf).isGreaterThan(singleConf)
    }

    @Test
    fun `absent concept yields no candidates`() {
        assertThat(fusion.candidatesFor("helicopter", FusedSignals(caption = "pasta night"))).isEmpty()
    }
}
