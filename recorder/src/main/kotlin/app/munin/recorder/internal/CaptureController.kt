package app.munin.recorder.internal

import app.munin.core.model.CaptureEvent
import app.munin.recorder.RecorderRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the capture event bus and capture state — the single point every capture
 * source feeds into. Bound to [RecorderRepository]; the ingestion method
 * [ingest] is internal to the subsystem.
 */
@Singleton
internal class CaptureController
    @Inject
    constructor() : RecorderRepository {
        private val eventBus =
            MutableSharedFlow<CaptureEvent>(
                replay = 0,
                extraBufferCapacity = EVENT_BUFFER,
            )
        override val captureEvents: SharedFlow<CaptureEvent> = eventBus.asSharedFlow()

        // Two independent inputs; capture is live only when BOTH hold. Single source of truth so a
        // Stop can never leave the a11y consumer running with the indicator off (and vice-versa).
        private val accessibilityConnected = MutableStateFlow(false)
        private val userCaptureEnabled = MutableStateFlow(false)
        private val capturing = MutableStateFlow(false)
        override val isCapturing: StateFlow<Boolean> = capturing.asStateFlow()

        override fun setAccessibilityConnected(connected: Boolean) {
            accessibilityConnected.value = connected
            recompute()
        }

        override fun setUserCaptureEnabled(enabled: Boolean) {
            userCaptureEnabled.value = enabled
            recompute()
        }

        private fun recompute() {
            capturing.value = accessibilityConnected.value && userCaptureEnabled.value
        }

        /** Publishes a capture event to downstream consumers (non-blocking). */
        fun ingest(event: CaptureEvent): Boolean = eventBus.tryEmit(event)

        private companion object {
            const val EVENT_BUFFER = 64
        }
    }
