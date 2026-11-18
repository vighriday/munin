package app.munin.selfcheck

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.DispatcherProvider
import app.munin.core.database.selfcheck.SelfCheckResult
import app.munin.core.database.selfcheck.SelfCheckRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SelfCheckUiState(
    val running: Boolean = false,
    val results: List<SelfCheckResult> = emptyList(),
) {
    val allPassed: Boolean get() = results.isNotEmpty() && results.all { it.passed }
}

/**
 * Drives the debug-only on-device self-checks (real SQLCipher + Keystore) surfaced in the Home header.
 * [isAvailable] is true only in a debuggable build, so a real user never sees the control.
 */
@HiltViewModel
class SelfCheckViewModel
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val runner: SelfCheckRunner,
        private val dispatchers: DispatcherProvider,
    ) : ViewModel() {
        val isAvailable: Boolean =
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        private val _uiState = MutableStateFlow(SelfCheckUiState())
        val uiState: StateFlow<SelfCheckUiState> = _uiState.asStateFlow()

        fun run() {
            if (_uiState.value.running) return
            _uiState.value = SelfCheckUiState(running = true)
            viewModelScope.launch {
                val results = withContext(dispatchers.io) { runner.runAll() }
                _uiState.value = SelfCheckUiState(running = false, results = results)
            }
        }
    }
