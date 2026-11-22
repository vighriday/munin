package app.munin.core.ai.firebase

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Decides whether a fetch will reach the network, and so whether it needs a ledger row. */
class RemoteFetchDueTest {
    private val interval = 12L * 60 * 60
    private val intervalMs = interval * 1_000

    @Test
    fun `a phone that never fetched is due`() {
        assertThat(remoteFetchDue(lastFetchMs = -1, nowMs = 1_000, intervalSeconds = interval)).isTrue()
    }

    @Test
    fun `inside the window nothing reaches the network`() {
        assertThat(remoteFetchDue(lastFetchMs = 1_000, nowMs = 1_000 + intervalMs - 1, interval)).isFalse()
    }

    @Test
    fun `at the end of the window a fetch is due`() {
        assertThat(remoteFetchDue(lastFetchMs = 1_000, nowMs = 1_000 + intervalMs, interval)).isTrue()
    }
}
