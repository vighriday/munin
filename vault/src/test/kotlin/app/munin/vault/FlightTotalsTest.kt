package app.munin.vault

import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.ReasonCode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The Flights totals are added up from the recorded requests, the same way the web adds them. */
class FlightTotalsTest {
    private val now = 30L * DAY_MS

    private fun call(
        origin: DataOrigin?,
        bytes: Long = 100,
        task: AiTask? = AiTask.REEL_SUMMARY,
        reasons: List<ReasonCode> = emptyList(),
        at: Long = now - 1_000,
    ) = FlightFact(at, LedgerEventKind.AI_CALL, task, origin, reasons, bytes)

    @Test
    fun `nothing sent adds up to zero`() {
        assertThat(FlightTotals.of(emptyList(), now)).isEqualTo(FlightTotals())
    }

    @Test
    fun `captions are counted only within the last seven days`() {
        val totals =
            FlightTotals.of(
                listOf(
                    call(DataOrigin.CREATOR_TEXT),
                    call(DataOrigin.CREATOR_TEXT, at = now - 6 * DAY_MS),
                    call(DataOrigin.CREATOR_TEXT, at = now - 8 * DAY_MS),
                ),
                now,
            )
        assertThat(totals.captionsThisWeek).isEqualTo(2)
        assertThat(totals.totalRequests).isEqualTo(3)
        assertThat(totals.historyBytes).isEqualTo(0)
    }

    @Test
    fun `a minimized Boost request is not history sent whole`() {
        val totals =
            FlightTotals.of(
                listOf(
                    call(
                        DataOrigin.USER_AGGREGATE,
                        task = AiTask.MIRROR_NARRATIVE,
                        reasons = listOf(ReasonCode.CLOUD_MINIMIZED_BOOST),
                    ),
                ),
                now,
            )
        assertThat(totals.historyBytes).isEqualTo(0)
        assertThat(totals.minimizedRequests).isEqualTo(1)
    }

    @Test
    fun `history that left whole would be counted, so the zero is a measurement`() {
        val totals =
            FlightTotals.of(
                listOf(call(DataOrigin.USER_PRIVATE, bytes = 42, task = AiTask.ANSWER)),
                now,
            )
        assertThat(totals.historyBytes).isEqualTo(42)
    }

    @Test
    fun `a frame or pixels would count as an image sent`() {
        val totals =
            FlightTotals.of(
                listOf(
                    call(DataOrigin.PIXELS, task = AiTask.FRAME_DESCRIBE),
                    call(DataOrigin.CREATOR_TEXT, task = AiTask.FRAME_DESCRIBE),
                ),
                now,
            )
        assertThat(totals.imagesSent).isEqualTo(2)
    }

    @Test
    fun `model downloads and config fetches count as requests but carry no data`() {
        val download = FlightFact(now, LedgerEventKind.MODEL_DOWNLOAD, null, null, emptyList(), 0)
        val totals = FlightTotals.of(listOf(download, call(DataOrigin.CREATOR_TEXT)), now)
        assertThat(totals.totalRequests).isEqualTo(2)
        assertThat(totals.captionsThisWeek).isEqualTo(1)
        assertThat(totals.historyBytes).isEqualTo(0)
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
