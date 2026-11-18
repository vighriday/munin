package app.munin.recorder.projection.internal

import app.munin.core.common.MuninClock
import app.munin.observability.PowerBudget

/**
 * Adaptive frame-sampling policy. Pixel capture samples one frame per reel-dwell, NOT
 * continuously, and only when the [PowerBudget] has headroom — this is the first real consumer of the
 * budget (the live drain feed comes from `BatteryDrainCollector`). Under budget pressure the cadence
 * backs off, so a hot / draining device throttles itself. Pure + JVM-testable (time + budget injected).
 */
class FrameSampler(
    private val powerBudget: PowerBudget,
    private val clock: MuninClock,
) {
    /** Whether a frame may be sampled right now — the hard budget gate. */
    fun shouldSampleNow(): Boolean = powerBudget.mayRunHeavyWork(clock.now().toEpochMilli())

    /**
     * Delay before the next sample, backing off as the hourly budget fills. At <50% of the hourly cap
     * it runs at the base cadence; approaching the cap it stretches toward the max interval so capture
     * degrades gracefully instead of hard-stopping.
     */
    fun nextDelayMs(): Long {
        val now = clock.now().toEpochMilli()
        val used = powerBudget.hourlyUsedPercent(now)
        val fraction = (used / HOURLY_CAP_REF).coerceIn(0.0, 1.0)
        return (SAMPLE_BASE_MS + fraction * (SAMPLE_MAX_MS - SAMPLE_BASE_MS)).toLong()
    }

    companion object {
        private const val SAMPLE_BASE_MS = 1_200L // ~one frame per reel-dwell at rest
        private const val SAMPLE_MAX_MS = 6_000L // backed-off cadence under budget pressure
        private const val HOURLY_CAP_REF = 1.5 // matches PowerBudget.DEFAULT_HOURLY_CAP
    }
}
