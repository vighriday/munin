package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConfidenceTest {
    @Test
    fun `banding boundaries match the canonical ladder`() {
        assertThat(Confidence(1.0f).band).isEqualTo(ConfidenceBand.HIGH)
        assertThat(Confidence(0.85f).band).isEqualTo(ConfidenceBand.HIGH)
        assertThat(Confidence(0.8499f).band).isEqualTo(ConfidenceBand.MEDIUM)
        assertThat(Confidence(0.60f).band).isEqualTo(ConfidenceBand.MEDIUM)
        assertThat(Confidence(0.5999f).band).isEqualTo(ConfidenceBand.LOW)
        assertThat(Confidence(0.40f).band).isEqualTo(ConfidenceBand.LOW)
        assertThat(Confidence(0.3999f).band).isEqualTo(ConfidenceBand.SUPPRESSED)
        assertThat(Confidence(0.0f).band).isEqualTo(ConfidenceBand.SUPPRESSED)
    }

    @Test
    fun `constants are the documented thresholds`() {
        assertThat(Confidence.HIGH_THRESHOLD).isEqualTo(0.85f)
        assertThat(Confidence.MEDIUM_THRESHOLD).isEqualTo(0.60f)
        assertThat(Confidence.LOW_THRESHOLD).isEqualTo(0.40f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects values above 1`() {
        Confidence(1.0001f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects negative values`() {
        Confidence(-0.01f)
    }
}
