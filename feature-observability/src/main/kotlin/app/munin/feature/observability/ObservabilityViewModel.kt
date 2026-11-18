package app.munin.feature.observability

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.observability.AuditTrail
import app.munin.observability.DeviceVitalsReader
import app.munin.observability.ObservabilityCenter
import app.munin.observability.action.ActionInventoryHolder
import app.munin.observability.export.AuditExportWriter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject

/**
 * Feeds the God View. Combines the [ObservabilityCenter]'s live snapshot with the audit
 * trail's newest lines into one [ObservabilityUiState]. Starting the center is idempotent
 * so opening the panel guarantees collection is running even if nothing started it earlier.
 */
@HiltViewModel
class ObservabilityViewModel
    @Inject
    constructor(
        private val center: ObservabilityCenter,
        private val auditTrail: AuditTrail,
        private val exportWriter: AuditExportWriter,
        private val vitalsReader: DeviceVitalsReader,
        actionInventory: ActionInventoryHolder,
    ) : ViewModel() {
        init {
            center.start()
        }

        /** Re-reads live device vitals every [VITALS_TICK_MS] while the panel is subscribed. Cold, so
         *  it stops when the God View is closed — no background polling. */
        private val vitalsFlow =
            flow {
                while (true) {
                    emit(vitalsReader.read())
                    delay(VITALS_TICK_MS)
                }
            }

        val uiState: StateFlow<ObservabilityUiState> =
            combine(
                center.snapshot,
                vitalsFlow,
                auditTrail.observeRecent(RECENT_AUDIT),
                actionInventory.latest,
            ) { snapshot, vitals, audit, actions ->
                ObservabilityUiState(
                    snapshot = snapshot,
                    vitals = vitals,
                    recentAudit = audit,
                    actions = actions,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = ObservabilityUiState(),
            )

        /**
         * Write the full, ordered audit trail to JSON under [dir] (the app's private files dir,
         * supplied by the Android surface) and return what was written so the caller can share the
         * file. This is the panel's "pull the receipt" exit; [stampMs] names the snapshot copy.
         */
        suspend fun exportAudit(
            dir: File,
            stampMs: Long,
        ): AuditExportWriter.Result = exportWriter.write(dir, stampMs)

        private companion object {
            const val RECENT_AUDIT = 100
            const val STOP_TIMEOUT_MS = 5_000L
            const val VITALS_TICK_MS = 2_000L
        }
    }
