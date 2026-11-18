package app.munin.observability

import app.munin.observability.internal.SnapshotReducer
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import java.time.Instant

/**
 * Facts about the device + current capture context the God View must show:
 * which device is being scraped, its id/model, the foreground app + package, the active
 * adapter, the session, and permission-grant state. Real values are read on-device (Build.*,
 * an install-scoped id, the a11y foreground package, adapter registry, grant checks) and
 * passed in here — this type is pure so the reporting is testable without Android.
 */
data class DeviceInfo(
    val deviceId: String? = null,
    val deviceModel: String? = null,
    val androidRelease: String? = null,
    val sessionId: String? = null,
    val foregroundApp: String? = null,
    val foregroundPackage: String? = null,
    val activeAdapter: String? = null,
    val adapterVersion: String? = null,
    val grants: Map<String, Boolean> = emptyMap(),
)

/**
 * Publishes [DeviceInfo] to the bus as an IDENTITY event, mapping each field onto the
 * attribute keys the [SnapshotReducer] folds into [app.munin.observability.model.DeviceSessionIdentity].
 * Emit whenever identity changes (capture start, foreground-app switch, adapter change,
 * grant change) — the panel patches field-by-field, so partial updates are fine.
 */
fun TelemetryBus.reportIdentity(
    info: DeviceInfo,
    now: Instant,
) {
    val attrs =
        buildMap {
            info.deviceId?.let { put(SnapshotReducer.ATTR_DEVICE_ID, it) }
            info.deviceModel?.let { put(SnapshotReducer.ATTR_DEVICE_MODEL, it) }
            info.androidRelease?.let { put(SnapshotReducer.ATTR_ANDROID_RELEASE, it) }
            info.foregroundApp?.let { put(SnapshotReducer.ATTR_FOREGROUND_APP, it) }
            info.foregroundPackage?.let { put(SnapshotReducer.ATTR_FOREGROUND_PACKAGE, it) }
            info.activeAdapter?.let { put(SnapshotReducer.ATTR_ACTIVE_ADAPTER, it) }
            info.adapterVersion?.let { put(SnapshotReducer.ATTR_ADAPTER_VERSION, it) }
            info.grants.forEach { (name, granted) -> put(SnapshotReducer.GRANT_PREFIX + name, granted.toString()) }
        }
    emit(
        TelemetryEvent(
            at = now,
            kind = TelemetryKind.IDENTITY,
            component = ComponentType.CAPTURE_SERVICE,
            label = "identity",
            state = HealthState.HEALTHY,
            severity = Severity.INFO,
            message = info.foregroundApp?.let { "foreground: $it" },
            sessionId = info.sessionId,
            attributes = attrs,
        ),
    )
}
