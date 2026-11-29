package app.munin.core.ai.inference

import app.munin.core.common.MuninClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spaces requests to the cloud so a burst, such as the sample reels filling their cards together, stays
 * inside the Gemini free tier's per-minute quota instead of failing over to the rules. A request past the
 * minute's allowance waits for the oldest one in the window to age out; nothing is dropped.
 */
@Singleton
class CloudPacer internal constructor(
    private val clock: MuninClock,
    private val perMinute: Int,
) {
    @Inject
    internal constructor(clock: MuninClock) : this(clock, PER_MINUTE)

    private val mutex = Mutex()
    private val recent = ArrayDeque<Long>()

    /** Returns when this request may be sent. */
    suspend fun awaitTurn() {
        mutex.withLock {
            val now = clock.now().toEpochMilli()
            while (recent.isNotEmpty() && now - recent.first() >= WINDOW_MS) recent.removeFirst()
            if (recent.size >= perMinute) {
                val wait = recent.first() + WINDOW_MS - now
                if (wait > 0) delay(wait)
                recent.removeFirst()
            }
            recent.addLast(clock.now().toEpochMilli())
        }
    }

    internal companion object {
        /** Well under the free tier's limit, measured at 30 or more a minute and shared by every user. */
        const val PER_MINUTE = 20
        const val WINDOW_MS = 60_000L
    }
}
