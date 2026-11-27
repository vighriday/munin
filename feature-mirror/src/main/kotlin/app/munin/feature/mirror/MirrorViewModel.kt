package app.munin.feature.mirror

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The "This week" narrative: being written, written, or absent because nothing was watched. */
sealed interface WeekStoryState {
    data object Writing : WeekStoryState

    data object None : WeekStoryState

    data class Ready(
        val story: WeekStory,
    ) : WeekStoryState
}

/**
 * The Attention Mirror ViewModel. Collects the live [MirrorReport] stream and
 * exposes it as UI state. Descriptive only — see [MirrorMetrics] for the no-fabrication contract.
 * The "This week" narrative is written once per visit, not on every new span, so a busy capture
 * session doesn't keep re-running a model.
 */
@HiltViewModel
class MirrorViewModel
    @Inject
    constructor(
        mirror: Mirror,
        private val narrator: MirrorNarrator,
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

        private val _story = MutableStateFlow<WeekStoryState>(WeekStoryState.Writing)
        val story: StateFlow<WeekStoryState> = _story.asStateFlow()

        init {
            viewModelScope.launch {
                _story.value =
                    try {
                        narrator.thisWeek()?.let { WeekStoryState.Ready(it) } ?: WeekStoryState.None
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The narrative is a summary of numbers shown below it; without it the Mirror
                        // is still complete, so a failed read drops the section instead of the screen.
                        WeekStoryState.None
                    }
            }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
