package app.munin.observability.internal

import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentStatus
import app.munin.observability.model.ComponentType
import app.munin.observability.model.DeviceSessionIdentity
import app.munin.observability.model.HealthState
import app.munin.observability.model.ObservabilitySnapshot
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind

/**
 * Folds the telemetry event stream into an [ObservabilitySnapshot] — the pure brain of
 * the single-pane view. Deterministic and side-effect-free (no clock, no IO) so it is
 * exhaustively unit-testable: the same events always yield the same panel state.
 *
 * Rules:
 * - Each [ComponentType]+`label` collapses to one [ComponentStatus]; the latest event
 *   wins for health/message/metrics, and HEARTBEAT metrics merge into the running set.
 * - IDENTITY events patch the [DeviceSessionIdentity] field-by-field (null = "no change").
 * - Counters tally events by kind and by component for the panel's headline numbers.
 * - A bounded tail of recent audit lines is retained for the "latest activity" strip.
 */
class SnapshotReducer(
    private val recentLimit: Int = DEFAULT_RECENT,
) {
    fun reduce(
        events: List<TelemetryEvent>,
        recentAudit: List<AuditRecord>,
    ): ObservabilitySnapshot {
        if (events.isEmpty()) return ObservabilitySnapshot.EMPTY

        val statuses = LinkedHashMap<String, ComponentStatus>()
        val counters = LinkedHashMap<String, Long>()
        var identity = DeviceSessionIdentity.UNKNOWN
        var latest = events.first().at

        for (event in events) {
            if (event.at.isAfter(latest)) latest = event.at
            tally(counters, event)
            if (event.kind == TelemetryKind.IDENTITY) {
                identity = patchIdentity(identity, event)
            }
            statuses[keyOf(event)] = foldStatus(statuses[keyOf(event)], event)
        }

        return ObservabilitySnapshot(
            updatedAt = latest,
            components = statuses.values.sortedBy { it.component.ordinal },
            identity = identity,
            counters = counters,
            recentAudit = recentAudit.takeLast(recentLimit),
        )
    }

    private fun keyOf(event: TelemetryEvent): String = "${event.component}:${event.label}"

    private fun foldStatus(
        prior: ComponentStatus?,
        event: TelemetryEvent,
    ): ComponentStatus {
        val mergedMetrics =
            when (event.kind) {
                // Heartbeats refresh metrics; other kinds keep the last-known metric set.
                TelemetryKind.HEARTBEAT -> (prior?.metrics.orEmpty()) + event.attributes
                else -> prior?.metrics.orEmpty()
            }
        val health = resolveHealth(prior?.health, event)
        return ComponentStatus(
            component = event.component,
            label = event.label,
            health = health,
            lastMessage = event.message ?: prior?.lastMessage,
            lastSeen = event.at,
            eventCount = (prior?.eventCount ?: 0L) + 1L,
            metrics = mergedMetrics,
        )
    }

    /**
     * A heartbeat/data event should not *downgrade* a component that a lifecycle event
     * declared FAILED/STOPPED — only a lifecycle event (or a known state) moves the light.
     * Events with [HealthState.UNKNOWN] leave the prior health intact.
     */
    private fun resolveHealth(
        prior: HealthState?,
        event: TelemetryEvent,
    ): HealthState =
        when {
            event.kind == TelemetryKind.LIFECYCLE -> event.state
            event.state == HealthState.UNKNOWN -> prior ?: HealthState.UNKNOWN
            prior == HealthState.FAILED || prior == HealthState.STOPPED -> prior
            else -> event.state
        }

    private fun tally(
        counters: MutableMap<String, Long>,
        event: TelemetryEvent,
    ) {
        counters.merge("kind.${event.kind}", 1L, Long::plus)
        counters.merge("component.${event.component}", 1L, Long::plus)
        if (event.kind == TelemetryKind.DATA) counters.merge("data.total", 1L, Long::plus)
    }

    private fun patchIdentity(
        current: DeviceSessionIdentity,
        event: TelemetryEvent,
    ): DeviceSessionIdentity {
        val a = event.attributes
        return current.copy(
            deviceId = a[ATTR_DEVICE_ID] ?: current.deviceId,
            deviceModel = a[ATTR_DEVICE_MODEL] ?: current.deviceModel,
            androidRelease = a[ATTR_ANDROID_RELEASE] ?: current.androidRelease,
            sessionId = event.sessionId ?: a[ATTR_SESSION_ID] ?: current.sessionId,
            foregroundApp = a[ATTR_FOREGROUND_APP] ?: current.foregroundApp,
            foregroundPackage = a[ATTR_FOREGROUND_PACKAGE] ?: current.foregroundPackage,
            activeAdapter = a[ATTR_ACTIVE_ADAPTER] ?: current.activeAdapter,
            adapterVersion = a[ATTR_ADAPTER_VERSION] ?: current.adapterVersion,
            grants = current.grants + parseGrants(a),
        )
    }

    private fun parseGrants(attributes: Map<String, String>): Map<String, Boolean> =
        attributes
            .filterKeys { it.startsWith(GRANT_PREFIX) }
            .map { (k, v) -> k.removePrefix(GRANT_PREFIX) to v.toBoolean() }
            .toMap()

    companion object {
        const val DEFAULT_RECENT = 100

        // Identity attribute keys — the contract producers use to report device/session facts.
        const val ATTR_DEVICE_ID = "device.id"
        const val ATTR_DEVICE_MODEL = "device.model"
        const val ATTR_ANDROID_RELEASE = "device.androidRelease"
        const val ATTR_SESSION_ID = "session.id"
        const val ATTR_FOREGROUND_APP = "foreground.app"
        const val ATTR_FOREGROUND_PACKAGE = "foreground.package"
        const val ATTR_ACTIVE_ADAPTER = "adapter.name"
        const val ATTR_ADAPTER_VERSION = "adapter.version"

        /** Prefix for permission grants, e.g. `grant.accessibility=true`. */
        const val GRANT_PREFIX = "grant."

        /** The full set of components, so the panel can seed every row as UNKNOWN/absent. */
        val ALL_COMPONENTS: List<ComponentType> = ComponentType.entries
    }
}
