package app.munin.recorder.projection

import android.content.Intent
import kotlinx.coroutines.flow.StateFlow

/**
 * Owns the MediaProjection token + VirtualDisplay lifecycle. A SEPARATE opt-in from a11y
 * capture: projection runs only when the token is granted AND `recorder.isCapturing` is true, and the
 * VirtualDisplay is torn down the instant capture pauses. Raw frame bytes never enter the domain — the
 * controller reduces each frame to a [app.munin.recorder.projection.internal.SampledFrame] (luma +
 * lazy bitmap provider) for the [app.munin.recorder.projection.internal.FramePipeline], which persists
 * only derived data.
 */
interface ProjectionController {
    /** Whether a live projection + VirtualDisplay is currently held. */
    val isProjecting: StateFlow<Boolean>

    /** Called once per Session after the user grants the screen-capture consent dialog. */
    fun onTokenGranted(
        resultCode: Int,
        data: Intent,
    )

    /** Release the token + VirtualDisplay now (capture paused / stopped / screen off). Idempotent. */
    fun stop()
}
