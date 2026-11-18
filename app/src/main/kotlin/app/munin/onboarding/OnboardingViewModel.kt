package app.munin.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.DispatcherProvider
import app.munin.core.datastore.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Whether the first-run flow still needs to be shown. Null = not yet read (render nothing, briefly). */
@HiltViewModel
class OnboardingViewModel
    @Inject
    constructor(
        private val settings: SettingsDataStore,
        private val dispatchers: DispatcherProvider,
    ) : ViewModel() {
        /**
         * Null until the persisted flag has actually been read. The initial value must NOT be `false`:
         * that would flash the onboarding flow at every launch for users who long ago finished it,
         * before the real value arrived from disk.
         */
        val onboardingComplete: StateFlow<Boolean?> =
            settings.onboardingComplete
                .map { it }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        fun complete() {
            viewModelScope.launch {
                withContext(dispatchers.io) { settings.setOnboardingComplete(true) }
            }
        }
    }
