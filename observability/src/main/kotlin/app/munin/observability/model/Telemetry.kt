package app.munin.observability.model

import java.time.Instant

/*
 * The single-pane observability vocabulary (design rule: one panel showing EVERY
 * running process, health signal, device fact, and datum end-to-end). Every layer —
 * capture, scraping, the extractor DAG, the Vault, ML engines — emits TelemetryEvents
 * onto one bus. Two consumers read that bus: a live in-memory view (the "God View")
 * and an append-only, exportable AuditRecord trail. Nothing here is mock — every
 * event traces to a real signal at its source.
 */

/** Every observable subsystem in Munin. Listed exhaustively so the panel can show a
 *  component as *present but idle* rather than silently omitting it. */
enum class ComponentType {
    CAPTURE_SERVICE,
    ACCESSIBILITY_SERVICE,
    FRAME_SAMPLER,
    NOTIFICATION_LISTENER,
    SENSOR_PROVIDER,
    APP_ADAPTER,
    SEGMENTER,
    INGESTION_QUEUE,
    EXTRACTOR_STAGE,
    ML_ENGINE,
    VAULT,
    KEY_VAULT,
    DATABASE,
    WORKER,
}

/**
 * Coarse liveness of a component, shown as its status light on the panel. Ordered
 * worst-last so a "max over children" rollup surfaces the most alarming state.
 */
enum class HealthState {
    UNKNOWN,
    IDLE,
    HEALTHY,
    DEGRADED,
    FAILED,
    STOPPED,
}

/** Severity of an audit line — drives filtering/coloring and what counts as an alert. */
enum class Severity { DEBUG, INFO, WARN, ERROR }

/**
 * The category of a telemetry event — what *kind* of fact it reports. Kept orthogonal
 * to [ComponentType] (who) and [Severity] (how loud) so the panel can pivot on any axis.
 */
enum class TelemetryKind {
    /** A component changed liveness (started, went idle, failed, stopped). */
    LIFECYCLE,

    /** A periodic "still alive" ping carrying current throughput/latency. */
    HEARTBEAT,

    /** A pipeline stage advanced for one item (started/finished/degraded/retried). */
    STAGE,

    /** A datum was produced (RawEvent, WatchSpan, Memory Object, extracted field). */
    DATA,

    /** Device / session / permission identity became known or changed. */
    IDENTITY,
}

/**
 * One immutable observation. `component` + `label` identify the emitter; `state` and
 * `message` describe what happened; `attributes` carries structured, PII-safe context
 * (throughput, latency, device model, field confidence, provenance) as flat key→value
 * strings so it serializes losslessly into the audit trail and renders as-is.
 */
data class TelemetryEvent(
    val at: Instant,
    val kind: TelemetryKind,
    val component: ComponentType,
    val label: String,
    val state: HealthState = HealthState.UNKNOWN,
    val severity: Severity = Severity.INFO,
    val message: String? = null,
    val sessionId: String? = null,
    val correlationId: String? = null,
    val attributes: Map<String, String> = emptyMap(),
) {
    init {
        require(label.isNotBlank()) { "TelemetryEvent.label must not be blank" }
    }
}

/**
 * A live snapshot of one component for the panel: its worst-known health, last message,
 * when it was last heard from, and its most recent metrics. Rebuilt continuously from
 * the event stream by the live-state reducer.
 */
data class ComponentStatus(
    val component: ComponentType,
    val label: String,
    val health: HealthState,
    val lastMessage: String?,
    val lastSeen: Instant,
    val eventCount: Long,
    val metrics: Map<String, String>,
)

/**
 * The whole God View in one value: per-component statuses, device/session identity,
 * headline counters, and the most recent audit lines — everything the single pane needs
 * to render without reaching back into any subsystem.
 */
data class ObservabilitySnapshot(
    val updatedAt: Instant,
    val components: List<ComponentStatus>,
    val identity: DeviceSessionIdentity,
    val counters: Map<String, Long>,
    val recentAudit: List<AuditRecord>,
) {
    /** Worst health across all components — the panel's single overall status light. */
    val overallHealth: HealthState
        get() = components.maxByOrNull { it.health.ordinal }?.health ?: HealthState.UNKNOWN

    companion object {
        val EMPTY =
            ObservabilitySnapshot(
                updatedAt = Instant.EPOCH,
                components = emptyList(),
                identity = DeviceSessionIdentity.UNKNOWN,
                counters = emptyMap(),
                recentAudit = emptyList(),
            )
    }
}

/**
 * Who/what is being observed right now — required on the panel: which device is being
 * scraped, its id/model, the foreground app + package, the active adapter, the session,
 * and permission-grant state. All fields nullable/UNKNOWN until reported.
 */
data class DeviceSessionIdentity(
    val deviceId: String?,
    val deviceModel: String?,
    val androidRelease: String?,
    val sessionId: String?,
    val foregroundApp: String?,
    val foregroundPackage: String?,
    val activeAdapter: String?,
    val adapterVersion: String?,
    val grants: Map<String, Boolean>,
) {
    companion object {
        val UNKNOWN =
            DeviceSessionIdentity(
                deviceId = null,
                deviceModel = null,
                androidRelease = null,
                sessionId = null,
                foregroundApp = null,
                foregroundPackage = null,
                activeAdapter = null,
                adapterVersion = null,
                grants = emptyMap(),
            )
    }
}

/**
 * The persisted, append-only audit line — the durable record the user called "the most
 * important part". Mirrors a [TelemetryEvent] but is the storage/export shape: stable
 * ordering by (`at`, `seq`), attributes flattened to a single string so it survives as
 * a plain row and exports cleanly to JSON.
 */
data class AuditRecord(
    val seq: Long,
    val at: Instant,
    val kind: TelemetryKind,
    val component: ComponentType,
    val label: String,
    val state: HealthState,
    val severity: Severity,
    val message: String?,
    val sessionId: String?,
    val correlationId: String?,
    val attributes: Map<String, String>,
)
