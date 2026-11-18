package app.munin.observability

import app.cash.turbine.test
import app.munin.observability.internal.DefaultTelemetryBus
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class TelemetryBusTest {
    private val now = Instant.parse("2026-07-06T00:00:00Z")

    @Test
    fun `emitted lifecycle event reaches a collector`() =
        runTest {
            val bus = DefaultTelemetryBus()
            bus.events.test {
                bus.lifecycle(ComponentType.CAPTURE_SERVICE, "capture", HealthState.HEALTHY, now)
                val event = awaitItem()
                assertEquals(ComponentType.CAPTURE_SERVICE, event.component)
                assertEquals(HealthState.HEALTHY, event.state)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `data helper stamps kind and message`() =
        runTest {
            val bus = DefaultTelemetryBus()
            bus.events.test {
                bus.data(
                    component = ComponentType.SEGMENTER,
                    label = "watchspan",
                    now = now,
                    message = "span closed",
                    correlationId = "mem-1",
                    attributes = mapOf("dwellMs" to "4200"),
                )
                val event = awaitItem()
                assertEquals("span closed", event.message)
                assertEquals("mem-1", event.correlationId)
                assertEquals("4200", event.attributes["dwellMs"])
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `replay buffer delivers recent events to a late subscriber`() =
        runTest {
            val bus = DefaultTelemetryBus()
            // Emit before anyone subscribes; the replay buffer should retain it.
            bus.heartbeat(ComponentType.FRAME_SAMPLER, "sampler", now, mapOf("fps" to "2"))
            bus.events.test {
                val event = awaitItem()
                assertEquals(ComponentType.FRAME_SAMPLER, event.component)
                assertEquals("2", event.attributes["fps"])
                cancelAndIgnoreRemainingEvents()
            }
        }
}
