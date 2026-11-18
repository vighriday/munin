package app.munin.feature.reflection.weekly

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.MuninClock
import app.munin.feature.reflection.WeeklyDelta
import app.munin.vault.WatchSpanRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * "What Changed This Week." Compares the last rolling 7 days against the 7 before that — a simple,
 * honest window (not calendar-week aligned; the two windows are equal-length so the deltas are fair).
 * Empty until there's meaningful history in the prior window.
 */
@HiltViewModel
class WeeklyViewModel
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val clock: MuninClock,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(WeeklyUiState())
        val uiState: StateFlow<WeeklyUiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                // Any failure reading the spans must land in a state the screen can render. Without
                // this the state stays at its `loading = true` default forever and the user sits on
                // "Comparing your weeks…" indefinitely — which reads as their history being missing
                // rather than unreadable (the same first-class-failure rule as Recall).
                _uiState.value =
                    try {
                        val now = clock.now().toEpochMilli()
                        val weekMs = 7L * 24 * 60 * 60 * 1000
                        val thisWeek = watchSpans.between(now - weekMs, now)
                        val lastWeek = watchSpans.between(now - 2 * weekMs, now - weekMs)
                        if (thisWeek.isEmpty() && lastWeek.isEmpty()) {
                            WeeklyUiState(loading = false, insufficientHistory = true)
                        } else {
                            WeeklyUiState(loading = false, comparison = WeeklyDelta.compare(thisWeek, lastWeek))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        WeeklyUiState(loading = false, failed = true)
                    }
            }
        }
    }
