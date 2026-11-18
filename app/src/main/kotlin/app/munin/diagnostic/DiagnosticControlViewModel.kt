package app.munin.diagnostic

import androidx.lifecycle.ViewModel
import app.munin.recorder.diagnostic.DiagnosticController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Surfaces the debug-only diagnostic capture control. [isAvailable] is false in a
 * release build, so the UI hides the whole affordance. Arming dumps the redacted structure of the
 * next N windows (view-ids only, all text redacted) so we can prove the surface gate against real
 * Instagram/YouTube trees.
 */
@HiltViewModel
class DiagnosticControlViewModel
    @Inject
    constructor(
        private val controller: DiagnosticController,
    ) : ViewModel() {
        val isAvailable: Boolean = controller.isAvailable
        val armedRemaining: StateFlow<Int> = controller.armedRemaining

        fun arm() = controller.arm(DUMP_WINDOW_COUNT)

        fun disarm() = controller.disarm()

        private companion object {
            const val DUMP_WINDOW_COUNT = 10
        }
    }
