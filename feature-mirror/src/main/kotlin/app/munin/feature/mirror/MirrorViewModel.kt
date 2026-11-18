package app.munin.feature.mirror

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * The Attention Mirror ViewModel. Collects the live [MirrorReport] stream and
 * exposes it as UI state. Descriptive only — see [MirrorMetrics] for the no-fabrication contract.
 */
@HiltViewModel
class MirrorViewModel
    @Inject
    constructor(
        mirror: Mirror,
    ) : ViewModel() {
        val uiState: StateFlow<MirrorUiState> =
            mirror
                .observe()
                .map { report ->
                    if (report.isEmpty) MirrorUiState.Empty else MirrorUiState.Ready(report)
                }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                    initialValue = MirrorUiState.Loading,
                )

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
