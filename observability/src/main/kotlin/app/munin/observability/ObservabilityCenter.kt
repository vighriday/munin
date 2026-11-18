package app.munin.observability

import app.munin.observability.model.ObservabilitySnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * The single public entry point to Munin's observability — the God View backbone.
 *
 * Producers (capture, scraping, extractor, Vault, ML engines) report through the
 * [TelemetryBus]; consumers (the single-pane UI, exports, audits) read [snapshot] and
 * [auditTrail]. This façade wires the bus to both a live reducer and the persisted audit
 * trail and starts those collectors, so the rest of the app depends on one thing.
 */
interface ObservabilityCenter {
    /** The bus every subsystem emits onto. */
    val bus: TelemetryBus

    /** The durable, exportable record of everything that happened. */
    val auditTrail: AuditTrail

    /**
     * The always-current God View: every component's health, device/session identity,
     * headline counters, and the recent audit tail — one value the panel renders.
     */
    val snapshot: StateFlow<ObservabilitySnapshot>

    /** Begin collecting the bus into the live snapshot and the audit trail. Idempotent. */
    fun start()

    /** Stop the collectors (e.g. on full app shutdown). */
    fun stop()
}
