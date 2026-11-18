package app.munin.feature.observability

import app.munin.observability.DeviceVitals
import app.munin.observability.action.ActionInventory
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ObservabilitySnapshot

/**
 * Everything the single-pane God View renders: the live snapshot (component health,
 * device/session identity, counters), the action inventory, the live device vitals (thermal / memory / battery /
 * capture), plus the newest audit lines. One immutable value so the screen is a pure function
 * of state.
 */
data class ObservabilityUiState(
    val snapshot: ObservabilitySnapshot = ObservabilitySnapshot.EMPTY,
    val vitals: DeviceVitals = DeviceVitals.EMPTY,
    val recentAudit: List<AuditRecord> = emptyList(),
    /** What the last captured reel advertised it could do. Read-only; see [ActionInventory]. */
    val actions: ActionInventory = ActionInventory.NONE,
)
