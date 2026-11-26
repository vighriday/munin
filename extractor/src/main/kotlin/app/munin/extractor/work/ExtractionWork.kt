package app.munin.extractor.work

import androidx.work.Constraints

/**
 * Stable work-name + `Data`-key contract for the extraction pipeline.
 * `:app` schedules these workers and other subsystems observe their
 * `WorkInfo`, so these strings are a stability contract. Only the item id crosses
 * `Data` (the 10 KB limit forbids passing signals).
 */
object ExtractionWork {
    const val TIER1_UNIQUE_PREFIX = "munin.extract.tier1"
    const val TIER2_UNIQUE_PREFIX = "munin.extract.tier2"

    /** The one drain that runs when the phone is next on a charger, for jobs Gemma has to do. */
    const val TIER2_CHARGING_WORK = "munin.extract.tier2.charging"
    const val KEY_CAPTURE_EVENT_ID = "captureEventId"

    /**
     * Tier-2 constraints: battery not low. AI tasks go through the privacy router, which picks Gemma, the
     * cloud (public text only) or defers, so on-device work no longer needs an idle phone or an unmetered
     * network, and the router itself defers cloud work on a metered network when no model can run.
     */
    fun tier2Constraints(): Constraints =
        Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

    /** Gemma work in the background also waits for a charger. */
    fun gemmaConstraints(): Constraints =
        Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .setRequiresCharging(true)
            .build()
}
