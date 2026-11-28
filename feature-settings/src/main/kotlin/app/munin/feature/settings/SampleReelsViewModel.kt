package app.munin.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninError
import app.munin.vault.SampleReels
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the sample reels are doing right now. */
enum class SampleWork { LOADING, REMOVING }

/** How the last load or removal ended. */
sealed interface SampleOutcome {
    /** [added] new sample reels were stored; zero means every one was already there. */
    data class Loaded(val added: Int) : SampleOutcome

    data class Removed(val removed: Int) : SampleOutcome

    data object LoadFailed : SampleOutcome

    data object RemoveFailed : SampleOutcome
}

/** The sample reels as Settings and the last onboarding step show them. */
data class SampleReelsUiState(
    /** Sample memories in the vault now. */
    val count: Int = 0,
    val work: SampleWork? = null,
    val outcome: SampleOutcome? = null,
) {
    val busy: Boolean get() = work != null
}

/**
 * Loads and removes the sample reels: original, synthetic reels written for Munin, so a person with no
 * Instagram or YouTube can try every feature. Shared by Settings and the last onboarding step.
 */
@HiltViewModel
class SampleReelsViewModel
    @Inject
    constructor(
        private val samples: SampleReels,
        private val dispatchers: DispatcherProvider,
    ) : ViewModel() {
        private val action = MutableStateFlow(SampleReelsUiState())

        val state: StateFlow<SampleReelsUiState> =
            combine(samples.count, action) { count, current -> current.copy(count = count) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SampleReelsUiState())

        /** Adds every sample reel the vault doesn't hold yet. */
        fun load() =
            run(SampleWork.LOADING, { samples.load() }) { result ->
                when (result) {
                    is AppResult.Success -> SampleOutcome.Loaded(result.data)
                    is AppResult.Failure -> SampleOutcome.LoadFailed
                }
            }

        /** Deletes every sample memory with everything made from it. */
        fun remove() =
            run(SampleWork.REMOVING, { samples.remove() }) { result ->
                when (result) {
                    is AppResult.Success -> SampleOutcome.Removed(result.data)
                    is AppResult.Failure -> SampleOutcome.RemoveFailed
                }
            }

        private fun run(
            work: SampleWork,
            block: suspend () -> AppResult<Int>,
            outcome: (AppResult<Int>) -> SampleOutcome,
        ) {
            if (action.value.busy) return
            action.value = SampleReelsUiState(work = work)
            viewModelScope.launch {
                val result =
                    try {
                        withContext(dispatchers.io) { block() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppResult.Failure(MuninError.Storage("sample reels ${work.name.lowercase()} failed", e))
                    }
                action.value = SampleReelsUiState(outcome = outcome(result))
            }
        }
    }
