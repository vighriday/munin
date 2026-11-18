package app.munin.recorder.internal

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp

/**
 * Decides session boundaries for capture. A **session** = one continuous
 * scroll sitting in one app. A new session starts when the foreground app changes OR more than
 * [gapMs] elapses since the last event in the same app. Pure + deterministic (time is passed in),
 * so it's fully unit-testable; the accessibility service owns one instance and drives it per event.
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
