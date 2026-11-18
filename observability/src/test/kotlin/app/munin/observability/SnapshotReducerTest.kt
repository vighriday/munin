package app.munin.observability

import app.munin.observability.internal.SnapshotReducer
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SnapshotReducerTest {
    private val reducer = SnapshotReducer()
    private val t0 = Instant.parse("2026-07-06T00:00:00Z")

    private fun ev(
        kind: TelemetryKind,
        component: ComponentType,
        label: String,
        state: HealthState = HealthState.UNKNOWN,
        atOffsetSec: Long = 0,
        message: String? = null,
        attributes: Map<String, String> = emptyMap(),
        sessionId: String? = null,
    ) = TelemetryEvent(
        at = t0.plusSeconds(atOffsetSec),
        kind = kind,
        component = component,
        label = label,
        state = state,
        message = message,
        attributes = attributes,
        sessionId = sessionId,
    )

    @Test
    fun `empty events yield EMPTY snapshot`() {
        val snap = reducer.reduce(emptyList(), emptyList())
        assertEquals(HealthState.UNKNOWN, snap.overallHealth)
        assertTrue(snap.components.isEmpty())
    }

    @Test
    fun `each component-label collapses to one status with latest wins`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.CAPTURE_SERVICE, "capture", HealthState.IDLE, 0),
                ev(TelemetryKind.LIFECYCLE, ComponentType.CAPTURE_SERVICE, "capture", HealthState.HEALTHY, 5),
            )
        val snap = reducer.reduce(events, emptyList())
        assertEquals(1, snap.components.size)
        assertEquals(HealthState.HEALTHY, snap.components.first().health)
        assertEquals(2L, snap.components.first().eventCount)
    }

    @Test
    fun `heartbeat does not downgrade a FAILED component`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.FRAME_SAMPLER, "sampler", HealthState.FAILED, 0),
                ev(
                    TelemetryKind.HEARTBEAT,
                    ComponentType.FRAME_SAMPLER,
                    "sampler",
                    HealthState.HEALTHY,
                    atOffsetSec = 2,
                    attributes = mapOf("fps" to "2"),
                ),
            )
        val snap = reducer.reduce(events, emptyList())
        val sampler = snap.components.single()
        // Health stays FAILED (only a lifecycle event can move it off a terminal state)...
        assertEquals(HealthState.FAILED, sampler.health)
        // ...but the heartbeat's metrics still merge in for visibility.
        assertEquals("2", sampler.metrics["fps"])
    }

    @Test
    fun `lifecycle can recover a component after failure`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.WORKER, "extract-worker", HealthState.FAILED, 0),
                ev(TelemetryKind.LIFECYCLE, ComponentType.WORKER, "extract-worker", HealthState.HEALTHY, 3),
            )
        val snap = reducer.reduce(events, emptyList())
        assertEquals(HealthState.HEALTHY, snap.components.single().health)
    }

    @Test
    fun `overall health is the worst across components`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.VAULT, "vault", HealthState.HEALTHY, 0),
                ev(TelemetryKind.LIFECYCLE, ComponentType.SEGMENTER, "segmenter", HealthState.DEGRADED, 1),
                ev(TelemetryKind.LIFECYCLE, ComponentType.DATABASE, "db", HealthState.HEALTHY, 2),
            )
        val snap = reducer.reduce(events, emptyList())
        assertEquals(HealthState.DEGRADED, snap.overallHealth)
    }

    @Test
    fun `identity events patch device and session field by field`() {
        val events =
            listOf(
                ev(
                    TelemetryKind.IDENTITY,
                    ComponentType.CAPTURE_SERVICE,
                    "identity",
                    attributes =
                        mapOf(
                            SnapshotReducer.ATTR_DEVICE_ID to "pixel-7-abc",
                            SnapshotReducer.ATTR_DEVICE_MODEL to "Pixel 7",
                            SnapshotReducer.GRANT_PREFIX + "accessibility" to "true",
                        ),
                ),
                ev(
                    TelemetryKind.IDENTITY,
                    ComponentType.APP_ADAPTER,
                    "identity",
                    atOffsetSec = 1,
                    attributes =
                        mapOf(
                            SnapshotReducer.ATTR_FOREGROUND_APP to "Instagram",
                            SnapshotReducer.ATTR_FOREGROUND_PACKAGE to "com.instagram.android",
                            SnapshotReducer.ATTR_ACTIVE_ADAPTER to "InstagramReelsAdapter",
                        ),
                ),
            )
        val snap = reducer.reduce(events, emptyList())
        val id = snap.identity
        assertEquals("pixel-7-abc", id.deviceId)
        assertEquals("Pixel 7", id.deviceModel)
        assertEquals("Instagram", id.foregroundApp)
        assertEquals("com.instagram.android", id.foregroundPackage)
        assertEquals("InstagramReelsAdapter", id.activeAdapter)
        assertEquals(true, id.grants["accessibility"])
    }

    @Test
    fun `counters tally by kind and by component and total data`() {
        val events =
            listOf(
                ev(TelemetryKind.DATA, ComponentType.SEGMENTER, "watchspan", HealthState.HEALTHY, 0),
                ev(TelemetryKind.DATA, ComponentType.EXTRACTOR_STAGE, "field", HealthState.HEALTHY, 1),
                ev(TelemetryKind.HEARTBEAT, ComponentType.SEGMENTER, "watchspan", HealthState.HEALTHY, 2),
            )
        val snap = reducer.reduce(events, emptyList())
        assertEquals(2L, snap.counters["kind.DATA"])
        assertEquals(1L, snap.counters["kind.HEARTBEAT"])
        assertEquals(2L, snap.counters["component.SEGMENTER"])
        assertEquals(2L, snap.counters["data.total"])
    }

    @Test
    fun `components are ordered deterministically by component type`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.VAULT, "vault", HealthState.HEALTHY, 0),
                ev(TelemetryKind.LIFECYCLE, ComponentType.CAPTURE_SERVICE, "capture", HealthState.HEALTHY, 1),
            )
        val snap = reducer.reduce(events, emptyList())
        // CAPTURE_SERVICE has a lower ordinal than VAULT, so it sorts first regardless of arrival order.
        assertEquals(ComponentType.CAPTURE_SERVICE, snap.components.first().component)
    }

    @Test
    fun `updatedAt tracks the latest event time even if out of order`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.VAULT, "vault", HealthState.HEALTHY, atOffsetSec = 10),
                ev(TelemetryKind.LIFECYCLE, ComponentType.VAULT, "vault", HealthState.HEALTHY, atOffsetSec = 3),
            )
        val snap = reducer.reduce(events, emptyList())
        assertEquals(t0.plusSeconds(10), snap.updatedAt)
    }

    @Test
    fun `severity ERROR events still fold without special-casing health when not lifecycle`() {
        val events =
            listOf(
                ev(TelemetryKind.LIFECYCLE, ComponentType.ML_ENGINE, "gemma", HealthState.HEALTHY, 0),
                TelemetryEvent(
                    at = t0.plusSeconds(1),
                    kind = TelemetryKind.DATA,
                    component = ComponentType.ML_ENGINE,
                    label = "gemma",
                    state = HealthState.DEGRADED,
                    severity = Severity.ERROR,
                    message = "slow inference",
                ),
            )
        val snap = reducer.reduce(events, emptyList())
        // A non-lifecycle DEGRADED with a known state downgrades a HEALTHY (non-terminal) component.
        assertEquals(HealthState.DEGRADED, snap.components.single().health)
        assertEquals("slow inference", snap.components.single().lastMessage)
    }
}
