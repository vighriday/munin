package app.munin.recorder

import app.munin.core.model.CaptureEvent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Recorder's public domain surface: a stream of [CaptureEvent]s and the current
 * capture on/off state. Downstream (the Extractor) consumes [captureEvents]; UI
 * observes [isCapturing]. The ingestion side is internal to the subsystem.
 *
 * Capture state has ONE source of truth to end the split-brain where two services each flipped a
 * flag (so Stop left the a11y consumer running with the indicator off). [isCapturing] is derived:
 * capture is live only when BOTH the accessibility engine is connected AND the user has enabled it.
 * The two inputs are set by their respective owners and can never disagree.
 */
interface RecorderRepository {
    val captureEvents: SharedFlow<CaptureEvent>

    /** Derived truth: `accessibilityConnected && userCaptureEnabled`. UI + the a11y consumer read this. */
    val isCapturing: StateFlow<Boolean>

    /** Set by [app.munin.recorder.service.MuninAccessibilityService] on (dis)connect. */
    fun setAccessibilityConnected(connected: Boolean)

    /** Set by the foreground service from the user's Start/Stop intent. */
    fun setUserCaptureEnabled(enabled: Boolean)
}
