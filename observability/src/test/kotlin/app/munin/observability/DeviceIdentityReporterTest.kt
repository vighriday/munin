package app.munin.observability

import app.munin.observability.internal.SnapshotReducer
import app.munin.observability.model.TelemetryKind
import app.munin.observability.testing.RecordingTelemetryBus
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class DeviceIdentityReporterTest {
    private val bus = RecordingTelemetryBus()
    private val now = Instant.parse("2026-07-06T00:00:00Z")

    @Test
    fun `reportIdentity emits one IDENTITY event with mapped attributes`() {
        bus.reportIdentity(
            DeviceInfo(
                deviceId = "pixel-7-abc",
                deviceModel = "Pixel 7",
                androidRelease = "14",
                sessionId = "sess-1",
                foregroundApp = "Instagram",
                foregroundPackage = "com.instagram.android",
                activeAdapter = "InstagramReelsAdapter",
                adapterVersion = "3",
                grants = mapOf("accessibility" to true, "notifications" to false),
            ),
            now,
        )
        val event = bus.byKind(TelemetryKind.IDENTITY).single()
        assertThat(event.attributes[SnapshotReducer.ATTR_DEVICE_ID]).isEqualTo("pixel-7-abc")
        assertThat(event.attributes[SnapshotReducer.ATTR_FOREGROUND_PACKAGE]).isEqualTo("com.instagram.android")
        assertThat(event.attributes[SnapshotReducer.GRANT_PREFIX + "accessibility"]).isEqualTo("true")
        assertThat(event.sessionId).isEqualTo("sess-1")
    }

    @Test
    fun `identity events fold into the snapshot's device identity`() {
        bus.reportIdentity(DeviceInfo(deviceModel = "Pixel 7", foregroundApp = "TikTok"), now)
        val snap = SnapshotReducer().reduce(bus.recorded, emptyList())
        assertThat(snap.identity.deviceModel).isEqualTo("Pixel 7")
        assertThat(snap.identity.foregroundApp).isEqualTo("TikTok")
    }

    @Test
    fun `partial updates patch only the provided fields`() {
        bus.reportIdentity(DeviceInfo(deviceModel = "Pixel 7"), now)
        bus.reportIdentity(DeviceInfo(foregroundApp = "TikTok"), now.plusSeconds(1))
        val snap = SnapshotReducer().reduce(bus.recorded, emptyList())
        // The second event didn't clear the model set by the first.
        assertThat(snap.identity.deviceModel).isEqualTo("Pixel 7")
        assertThat(snap.identity.foregroundApp).isEqualTo("TikTok")
    }
}
