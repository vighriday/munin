package app.munin.core.common

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Time abstraction — injected so time-dependent logic is deterministic in tests. */
interface MuninClock {
    fun now(): Instant
}

@Singleton
class SystemClock
    @Inject
    constructor() : MuninClock {
        override fun now(): Instant = Instant.now()
    }
