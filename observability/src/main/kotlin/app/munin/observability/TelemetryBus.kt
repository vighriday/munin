package app.munin.observability

import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import kotlinx.coroutines.flow.Flow

/**
 * The one seam every subsystem calls to report what it is doing. Producers depend only
 * on this; the wiring to the live panel and the persisted audit trail lives behind it.
 * Emission is fire-and-forget and must never throw back into the caller's hot path —
 * observing the system must not be able to break the system.
 */
interface TelemetryBus {
    /** Publish one observation. Non-blocking; never throws. */
    fun emit(event: TelemetryEvent)

    /** The live stream of all events, for the panel and the audit writer. */
    val events: Flow<TelemetryEvent>
}

/**
 * Ergonomic emit helpers so call sites stay one-liners and consistent. These construct
 * the [TelemetryEvent] (stamping time via the caller-provided [now]) and forward it.
 */
fun TelemetryBus.lifecycle(
    component: ComponentType,
    label: String,
    state: HealthState,
    now: java.time.Instant,
    message: String? = null,
    sessionId: String? = null,
    attributes: Map<String, String> = emptyMap(),
) = emit(
    TelemetryEvent(
        at = now,
        kind = TelemetryKind.LIFECYCLE,
        component = component,
        label = label,
        state = state,
        severity = if (state == HealthState.FAILED) Severity.ERROR else Severity.INFO,
        message = message,
        sessionId = sessionId,
        attributes = attributes,
    ),
)

fun TelemetryBus.heartbeat(
    component: ComponentType,
    label: String,
    now: java.time.Instant,
    metrics: Map<String, String>,
    sessionId: String? = null,
) = emit(
    TelemetryEvent(
        at = now,
        kind = TelemetryKind.HEARTBEAT,
        component = component,
        label = label,
        state = HealthState.HEALTHY,
        severity = Severity.DEBUG,
        sessionId = sessionId,
        attributes = metrics,
    ),
)

fun TelemetryBus.data(
    component: ComponentType,
    label: String,
    now: java.time.Instant,
    message: String,
    correlationId: String? = null,
    sessionId: String? = null,
    attributes: Map<String, String> = emptyMap(),
) = emit(
    TelemetryEvent(
        at = now,
        kind = TelemetryKind.DATA,
        component = component,
        label = label,
        state = HealthState.HEALTHY,
        severity = Severity.INFO,
        message = message,
        correlationId = correlationId,
        sessionId = sessionId,
        attributes = attributes,
    ),
)
