package app.munin.core.ui.component

import app.munin.core.model.ConfidenceBand
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Locks the under-claim discipline chip mapping — the JVM-testable core of
 * [ConfidenceChip]. HIGH renders plain (no chip), MEDIUM is soft ("inferred"), LOW is the
 * quarantined-disclosure label, SUPPRESSED never surfaces. The composable is visual and
 * unit-covered only through this pure mapping.
 */
class ConfidenceBandMappingTest {
    @Test
    fun `HIGH has no chip — the fact renders plain`() {
        assertThat(chipLabelFor(ConfidenceBand.HIGH)).isNull()
    }

    @Test
    fun `MEDIUM is labelled inferred`() {
        assertThat(chipLabelFor(ConfidenceBand.MEDIUM)).isEqualTo("inferred")
    }

    @Test
    fun `LOW is labelled low confidence`() {
        assertThat(chipLabelFor(ConfidenceBand.LOW)).isEqualTo("low confidence")
    }

    @Test
    fun `SUPPRESSED has no chip — it is never rendered`() {
        assertThat(chipLabelFor(ConfidenceBand.SUPPRESSED)).isNull()
    }
}
