package app.munin.observability.testing

import app.munin.observability.TelemetryBus
import app.munin.observability.model.ComponentType
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A synchronous, inspectable [TelemetryBus] for tests: it keeps every emitted event in
 * order so a producer's telemetry can be asserted directly, and still exposes an [events]
 * flow for collectors. Lives in `main` (not a test source set) so any module's tests can
 * inject it without a test-fixtures dependency cycle; it has no place in production wiring.
 */
class RecordingTelemetryBus : TelemetryBus {
    private val _events = mutableListOf<TelemetryEvent>()

    /** All events emitted so far, in emission order. */
    val recorded: List<TelemetryEvent> get() = _events.toList()

    private val flow = MutableSharedFlow<TelemetryEvent>(replay = REPLAY, extraBufferCapacity = BUFFER)

    override fun emit(event: TelemetryEvent) {
        _events += event
        flow.tryEmit(event)
    }

    override val events: Flow<TelemetryEvent> = flow

    fun clear() = _events.clear()

    /** Events emitted by a given component — a convenience for focused assertions. */
    fun byComponent(component: ComponentType): List<TelemetryEvent> = _events.filter { it.component == component }

    /** Events of a given kind. */
    fun byKind(kind: TelemetryKind): List<TelemetryEvent> = _events.filter { it.kind == kind }

    private companion object {
        const val REPLAY = 64
        const val BUFFER = 256
    }
}
