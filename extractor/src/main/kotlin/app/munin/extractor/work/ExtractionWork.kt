package app.munin.extractor.work

import androidx.work.Constraints
import androidx.work.NetworkType

/**
 * Stable work-name + `Data`-key contract for the extraction pipeline.
 * `:app` schedules these workers and other subsystems observe their
 * `WorkInfo`, so these strings are a stability contract. Only the item id crosses
 * `Data` (the 10 KB limit forbids passing signals).
 */
object ExtractionWork {
    const val TIER1_UNIQUE_PREFIX = "munin.extract.tier1"
    const val TIER2_UNIQUE_PREFIX = "munin.extract.tier2"
    const val KEY_CAPTURE_EVENT_ID = "captureEventId"

    /**
     * Tier-2 (night batch) constraints: charging + idle + battery-not-low + unmetered.
     * The background graph never depends on AICore/Nano downloads (AICore is
     * foreground-blocked); unmetered is for Gemma 4 / EmbeddingGemma weight fetches.
     */
    fun tier2Constraints(): Constraints =
        Constraints.Builder()
            .setRequiresCharging(true)
            .setRequiresDeviceIdle(true)
            .setRequiresBatteryNotLow(true)
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
}
