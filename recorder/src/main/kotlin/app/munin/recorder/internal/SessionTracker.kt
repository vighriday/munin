package app.munin.recorder.internal

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp

/**
 * Decides session boundaries for capture. A **session** = one continuous
 * scroll sitting in one app. A new session starts when the foreground app changes OR more than
 * [gapMs] elapses since the last sign of the sitting in the same app. Pure + deterministic (time is
 * passed in), so it's fully unit-testable; the capture pipeline owns one instance and drives it.
 */
class SessionTracker(
    private val gapMs: Long = DEFAULT_GAP_MS,
    private val idFactory: () -> SessionId = { SessionId.new() },
) {
    data class Active(
        val id: SessionId,
        val sourceApp: SourceApp,
        val startedAtMs: Long,
        var lastEventAtMs: Long,
    )

    private var active: Active? = null

    val current: Active? get() = active

    /** Result of feeding one event: the session it belongs to, and whether a NEW session began. */
    data class Tick(
        val session: Active,
        val started: Boolean,
        val previousEnded: Active?,
    )

    fun onEvent(
        sourceApp: SourceApp,
        atMs: Long,
    ): Tick {
        val prev = active
        val isNew = prev == null || prev.sourceApp != sourceApp || (atMs - prev.lastEventAtMs) > gapMs
        return if (isNew) {
            val ended = prev
            val fresh = Active(idFactory(), sourceApp, atMs, atMs)
            active = fresh
            Tick(fresh, started = true, previousEnded = ended)
        } else {
            prev!!.lastEventAtMs = atMs
            Tick(prev, started = false, previousEnded = null)
        }
    }

    /**
     * The sitting is still going at [atMs] without a new screen to read: the player is on screen and
     * the app still holds it. Keeps a long reel, or a pause, from splitting the session in two.
     */
    fun touch(atMs: Long) {
        active?.let { it.lastEventAtMs = maxOf(it.lastEventAtMs, atMs) }
    }

    /** Ends and returns the active session when nothing has kept it going for longer than the gap. */
    fun endIfIdle(atMs: Long): Active? {
        val session = active ?: return null
        if (atMs - session.lastEventAtMs <= gapMs) return null
        active = null
        return session
    }

    /** Force-close the active session (screen off / capture stop). Returns it if any. */
    fun end(): Active? {
        val ended = active
        active = null
        return ended
    }

    private companion object {
        const val DEFAULT_GAP_MS = 30_000L
    }
}
