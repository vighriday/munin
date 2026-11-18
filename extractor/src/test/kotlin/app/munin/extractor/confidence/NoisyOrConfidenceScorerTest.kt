package app.munin.extractor.confidence

import app.munin.core.model.ConfidenceBand
import app.munin.core.model.Modality
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.ModalityCandidate
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NoisyOrConfidenceScorerTest {
    private val scorer = NoisyOrConfidenceScorer()

    private fun candidate(
        conf: Float,
        weight: Float = 1f,
    ) = ModalityCandidate("x", Modality.CAPTION, conf, weight)

    @Test
    fun `empty candidates fuse to zero`() {
        assertThat(scorer.fuse(emptyList()).value).isEqualTo(0f)
    }

    @Test
    fun `single candidate fuses to its weighted probability`() {
        assertThat(scorer.fuse(listOf(candidate(0.7f))).value).isWithin(1e-4f).of(0.7f)
    }

    @Test
    fun `cross-modal agreement raises confidence above any single modality`() {
        // 1 - (1-0.7)(1-0.6) = 1 - 0.12 = 0.88  → lifts MEDIUM inputs to a HIGH result.
        val fused = scorer.fuse(listOf(candidate(0.7f), candidate(0.6f)))
        assertThat(fused.value).isWithin(1e-4f).of(0.88f)
        assertThat(fused.band).isEqualTo(ConfidenceBand.HIGH)
        assertThat(fused.value).isGreaterThan(0.7f)
    }

    @Test
    fun `weight attenuates a modality contribution`() {
        assertThat(scorer.fuse(listOf(candidate(0.8f, weight = 0.5f))).value).isWithin(1e-4f).of(0.4f)
    }

    @Test
    fun `verifyCitation is true only when grounded`() {
        val sources = FusedSignals(caption = "add the spaghetti and boil water")
        assertThat(scorer.verifyCitation("spaghetti", sources)).isTrue()
        assertThat(scorer.verifyCitation("teleportation device", sources)).isFalse()
    }
}
