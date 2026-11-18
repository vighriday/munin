package app.munin.extractor.guard

import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.extractor.model.FusedSignals
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class HallucinationGuardTest {
    private val guard = HallucinationGuard()
    private val sources = FusedSignals(caption = "creamy tomato pasta with fresh basil")

    private fun asserted(
        value: String,
        verified: Boolean = false,
    ) = Asserted(
        value = value,
        confidence = Confidence(0.9f),
        signalState = SignalState.OK,
        provenance = Provenance(Modality.FUSED, null, RunnerTier.ON_DEVICE_HIGH, null, "test@1", Instant.EPOCH),
        verified = verified,
    )

    @Test
    fun `grounded field is kept`() {
        assertThat(guard.verify(asserted("tomato"), sources)).isNotNull()
    }

    @Test
    fun `ungrounded field is dropped`() {
        assertThat(guard.verify(asserted("wagyu beef"), sources)).isNull()
    }

    @Test
    fun `user-verified field overrides the guard`() {
        assertThat(guard.verify(asserted("wagyu beef", verified = true), sources)).isNotNull()
    }

    @Test
    fun `verifyAll keeps only grounded fields`() {
        val fields = listOf(asserted("basil"), asserted("saffron"), asserted("pasta"))
        val kept = guard.verifyAll(fields, sources).mapNotNull { it.value }
        assertThat(kept).containsExactly("basil", "pasta")
    }
}
