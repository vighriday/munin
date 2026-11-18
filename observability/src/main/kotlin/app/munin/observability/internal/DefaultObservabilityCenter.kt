package app.munin.observability.internal

import app.munin.core.common.DispatcherProvider
import app.munin.observability.AuditTrail
import app.munin.observability.ObservabilityCenter
import app.munin.observability.TelemetryBus
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ObservabilitySnapshot
import app.munin.observability.model.TelemetryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wires the [TelemetryBus] to the live snapshot and the persisted [AuditTrail].
 *
 * On [start] it launches two collectors on a supervised scope: one folds every event
 * into the [SnapshotReducer] to produce the live [ObservabilitySnapshot]; the other
 * persists every event to the audit trail. A bounded in-memory window of recent events
 * feeds the reducer (health/identity/counters), so the panel reflects current state
 * without unbounded growth; the durable, exportable history lives in the audit trail,
 * which the UI observes directly for its "latest activity" strip. A supervisor job
 * isolates a failing collector so observability degrades rather than crashing the app.
 */
@Singleton
internal class DefaultObservabilityCenter
    @Inject
    constructor(
        override val bus: TelemetryBus,
        override val auditTrail: AuditTrail,
        private val dispatchers: DispatcherProvider,
    ) : ObservabilityCenter {
        private val reducer = SnapshotReducer()
        private val window = ArrayDeque<TelemetryEvent>()
        private val lock = Any()

        private val _snapshot = MutableStateFlow(ObservabilitySnapshot.EMPTY)
        override val snapshot: StateFlow<ObservabilitySnapshot> = _snapshot.asStateFlow()

        private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
        private var jobs: List<Job> = emptyList()

        override fun start() {
            synchronized(lock) {
                if (jobs.isNotEmpty()) return
                jobs =
                    listOf(
                        scope.launch { collectIntoSnapshot() },
                        scope.launch { persistToAudit() },
                    )
            }
        }

        override fun stop() {
            synchronized(lock) {
                jobs.forEach { it.cancel() }
                jobs = emptyList()
            }
        }

        private suspend fun collectIntoSnapshot() {
            bus.events.collect { event ->
                val eventsCopy =
                    synchronized(lock) {
                        window.addLast(event)
                        while (window.size > WINDOW) window.removeFirst()
                        window.toList()
                    }
                _snapshot.value = reducer.reduce(eventsCopy, recentAudit = emptyList())
            }
        }

        private suspend fun persistToAudit() {
            bus.events.collect { event ->
                // Heartbeats are high-volume, ephemeral health pings (they still drive the live snapshot)
                // — persisting every one grew audit_log without bound. Skip persisting them;
                // the durable trail keeps the meaningful LIFECYCLE/DATA/IDENTITY events. The periodic
                // MaintenanceWorker additionally purges the rest past the retention window.
                if (event.kind == app.munin.observability.model.TelemetryKind.HEARTBEAT) return@collect
                // seq is assigned by Room on insert; the domain copy carries 0 until read back.
                auditTrail.record(event.toRecord())
            }
        }

        private companion object {
            const val WINDOW = 512
        }
    }

/** In-flight [TelemetryEvent] → unsequenced [AuditRecord] (Room assigns the real seq). */
private fun TelemetryEvent.toRecord(): AuditRecord =
    AuditRecord(
        seq = 0L,
        at = at,
        kind = kind,
        component = component,
        label = label,
        state = state,
        severity = severity,
        message = message,
        sessionId = sessionId,
        correlationId = correlationId,
        attributes = attributes,
    )
