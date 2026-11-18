package app.munin.observability

/** Why heavy background work was allowed or refused — surfaced honestly rather than failing silently. */
enum class ComputeVerdict {
    /** Run it. */
    ALLOWED,

    /** The device is thermally throttled; running now would make the phone hotter and slower. */
    DEFERRED_THERMAL,

    /** Munin has already spent its battery allowance for the hour or the day. */
    DEFERRED_BATTERY_BUDGET,
}

/**
 * Reads whether the device is currently thermally throttled. Implemented in `:app` over
 * `PowerManager.getCurrentThermalStatus` — kept as a port so `:observability` and every consumer stay
 * free of Android system services (mirrors [DeviceVitalsReader]).
 */
fun interface ThermalStatusReader {
    /**
     * True when the OS reports thermal throttling at a level where heavy background work should stand
     * down. Must never throw: an unreadable status returns false, so a device that cannot report
     * thermals still does its work rather than deferring forever.
     */
    fun isThrottling(): Boolean
}

/**
 * The single gate that decides whether heavy background compute (Tier-2 extraction, model inference)
 * may run right now.
 *
 * Before this, the battery envelope was **accounted and displayed but never enforced** — [PowerBudget]
 * had one consumer, the not-yet-wired pixel-tier sampler, and nothing anywhere consulted thermal state.
 * Munin would happily run heavy ML on a phone that was already too hot, which on a budget device is
 * exactly how a background app earns itself a force-stop by the OEM.
 *
 * Order matters: thermal is checked FIRST. Heat is the acute problem — a hot phone throttles its CPU,
 * so the work would be slow AND make things worse — whereas the battery budget is a longer-horizon
 * fairness cap. Both are advisory deferrals, never failures: the caller retries later and the queue is
 * durable, so nothing is lost by waiting.
 */
class ComputeGate(
    private val powerBudget: PowerBudget,
    private val thermal: ThermalStatusReader,
) {
    fun evaluate(nowMs: Long): ComputeVerdict =
        when {
            // Never let an unreadable thermal API block work forever — the reader returns false on error.
            runCatching { thermal.isThrottling() }.getOrDefault(false) -> ComputeVerdict.DEFERRED_THERMAL
            !powerBudget.mayRunHeavyWork(nowMs) -> ComputeVerdict.DEFERRED_BATTERY_BUDGET
            else -> ComputeVerdict.ALLOWED
        }

    fun mayRun(nowMs: Long): Boolean = evaluate(nowMs) == ComputeVerdict.ALLOWED
}
