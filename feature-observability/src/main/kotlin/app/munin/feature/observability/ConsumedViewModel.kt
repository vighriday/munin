package app.munin.feature.observability

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.vault.SessionRepository
import app.munin.vault.WatchSpanRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Feeds the God View "Consumed" panel. Combines the Vault's live session + watch-span streams and
 * groups them (app → session → reels). Live: new reels appear under the active session as you
 * scroll; past sessions persist because they're in the encrypted DB.
 */
@HiltViewModel
class ConsumedViewModel
    @Inject
    constructor(
        sessions: SessionRepository,
        watchSpans: WatchSpanRepository,
    ) : ViewModel() {
        val uiState: StateFlow<ConsumedUiState> =
            combine(
                sessions.observeRecent(),
                watchSpans.observeRecent(RECENT_SPANS),
            ) { sessionList, spanList ->
                ConsumedGrouping.group(sessionList, spanList)
            }
                // group() is a multi-pass join/sort over up to RECENT_SPANS spans — run it off the main
                // thread so a hot capture stream doesn't drop frames while the tab is visible.
                .flowOn(Dispatchers.Default)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                    initialValue = ConsumedUiState(),
                )

        private companion object {
            const val RECENT_SPANS = 500
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
