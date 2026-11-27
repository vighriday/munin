package app.munin.recorder.service

import app.munin.core.model.SourceApp
import app.munin.recorder.CaptureAppPolicy

/** The checks an accessibility event must pass before any node tree is walked. */
internal object CaptureEventGate {
    /**
     * Only an allowlisted app the user has left on may be read at all. A sample reel is never captured:
     * it only enters the vault when the person asks for the sample reels.
     */
    fun mayRead(
        app: SourceApp,
        policy: CaptureAppPolicy,
    ): Boolean = app != SourceApp.UNKNOWN && app != SourceApp.SAMPLE && policy.isEnabled(app)

    /**
     * The tree to walk for an event from [eventPackage], or null when none can be trusted.
     *
     * The active window need not belong to the app that sent the event (split screen, the notification
     * shade, picture in picture), so its package has to match. The event's own source node is never a
     * fallback: a reel inside a DM, seen without the thread around it, passes the surface gate.
     */
    fun <N : Any> rootToWalk(
        activeRoot: N?,
        activeRootPackage: CharSequence?,
        eventPackage: String,
    ): N? = activeRoot?.takeIf { activeRootPackage?.toString() == eventPackage }
}
