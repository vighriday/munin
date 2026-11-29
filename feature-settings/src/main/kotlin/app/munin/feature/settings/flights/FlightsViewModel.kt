package app.munin.feature.settings.flights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.vault.FlightLog
import app.munin.vault.FlightRecord
import app.munin.vault.FlightTotals
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Everything the Flights screen shows, read live from the AI ledger. */
data class FlightsUiState(
    val loading: Boolean = true,
    val totals: FlightTotals = FlightTotals(),
    /** Every request that left the phone, newest first. */
    val flights: List<FlightRecord> = emptyList(),
    /** AI calls that stayed on the phone, newest first. */
    val stayed: List<FlightRecord> = emptyList(),
    /**
     * The ledger could not be read, for example because the vault is locked. A first-class state: a
     * screen that showed zero totals here would claim nothing left when it simply could not look.
     */
    val failed: Boolean = false,
)

/**
 * Backs the Flights screen. It only reads: the ledger is written by the inference layer before anything
 * is sent, so this list is the record of what left, not a log assembled after the fact.
 */
@HiltViewModel
class FlightsViewModel
    @Inject
    constructor(
        flightLog: FlightLog,
    ) : ViewModel() {
        val uiState: StateFlow<FlightsUiState> =
            combine(
                flightLog.observeTotals(),
                flightLog.observeFlights(),
                flightLog.observeStayed(),
            ) { totals, flights, stayed ->
                FlightsUiState(loading = false, totals = totals, flights = flights, stayed = stayed)
            }.catch { emit(FlightsUiState(loading = false, failed = true)) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), FlightsUiState())

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
