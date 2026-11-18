package app.munin.recorder.diagnostic

import android.content.Context
import android.content.pm.ApplicationInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Arms diagnostic capture for the next N windows. **Hard debug gate:** every path no-ops unless the
 * app is debuggable (release APKs are never debuggable), so this feature cannot run for a real user
 * even if the UI to arm it somehow shipped. The capture spine checks [consumeSlot] before producing a
 * redacted dump.
 */
@Singleton
class DiagnosticController
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        private val remaining = AtomicInteger(0)

        private val _armedRemaining = MutableStateFlow(0)

        /** How many more windows will be dumped (0 = disarmed). Drives the debug banner. */
        val armedRemaining: StateFlow<Int> = _armedRemaining.asStateFlow()

        /** True only in a debuggable build — the UI hides the whole control otherwise. */
        val isAvailable: Boolean get() = debuggable

        /** Arm for the next [count] windows. No-op in a non-debuggable build. */
        fun arm(count: Int) {
            if (!debuggable) return
            remaining.set(count.coerceAtLeast(0))
            _armedRemaining.value = remaining.get()
        }

        fun disarm() {
            remaining.set(0)
            _armedRemaining.value = 0
        }

        /** Consume one armed slot; returns true iff a dump should be produced for this window. */
        fun consumeSlot(): Boolean {
            if (!debuggable) return false
            while (true) {
                val current = remaining.get()
                if (current <= 0) return false
                if (remaining.compareAndSet(current, current - 1)) {
                    _armedRemaining.value = current - 1
                    return true
                }
            }
        }
    }
