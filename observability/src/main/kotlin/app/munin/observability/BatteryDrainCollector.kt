package app.munin.observability

/**
 * Turns a stream of raw battery-level readings into drain samples for [PowerBudget]. Each reading is a
 * (level%, timestamp) pair; a DROP from the previous level is the drain attributable to elapsed work,
 * fed to [PowerBudget.recordDrain]. A RISE or a steady level (charging / plugged / idle) only updates
 * the stored state and records nothing, and the first reading merely seeds state — so the budget never
 * counts charging as consumption.
 *
 * Pure + deterministic (level and timestamp are passed in) → fully JVM-unit-testable with no device. It
 * intentionally holds NO Android dependency: the `BatteryManager` broadcast reader that reads the live
 * `EXTRA_LEVEL`/`EXTRA_SCALE` and calls [onBatteryLevel] is a separate, device-proof-pending (📱) seam —
 * this class just accounts the already-read percent.
 */
class BatteryDrainCollector(
    private val powerBudget: PowerBudget,
) {
    private var lastLevel: Int? = null

    /**
     * Record a battery-level reading of [percent] (0–100) observed at [atMs] (epoch millis). On a DROP
     * (new level below the last), the delta is recorded as a drain at [atMs]. On a rise or an equal
     * reading, state is updated but nothing is recorded. The first call only seeds state.
     */
    fun onBatteryLevel(
        percent: Int,
        atMs: Long,
    ) {
        val previous = lastLevel
        if (previous != null && percent < previous) {
            powerBudget.recordDrain(atMs, (previous - percent).toDouble(), atMs)
        }
        lastLevel = percent
    }
}
