package app.munin.observability

/**
 * A live snapshot of device + app vitals for the God View (design rule: the single pane must show
 * every device/health metric, honestly). Every field is read live from the OS on-device; a value that
 * a given device/build does not expose is `null` and rendered as "—", never a fabricated number.
 *
 * Pure data — the Android reads happen in the `:app` [DeviceVitalsReader] impl, so this and the fold
 * into the God View state stay testable without Android.
 *
 * Temperatures are °C; memory is MB.
 */
data class DeviceVitals(
    // Thermal (null = zone not exposed by this device).
    val cpuTempC: Float? = null,
    val gpuTempC: Float? = null,
    val socTempC: Float? = null,
    val batteryTempC: Float? = null,
    /** True if the OS reports the device is thermally throttling (any zone past its trip point). */
    val throttling: Boolean? = null,
    // Memory (MB).
    val appPssMb: Int? = null,
    val appJavaHeapMb: Int? = null,
    val appNativeHeapMb: Int? = null,
    val deviceRamAvailMb: Int? = null,
    val deviceRamTotalMb: Int? = null,
    val deviceLowMemory: Boolean? = null,
    // Battery.
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    // Capture (the authoritative liveness — not scraped, read from the recorder).
    val capturing: Boolean? = null,
) {
    companion object {
        val EMPTY = DeviceVitals()
    }
}

/**
 * Reads a live [DeviceVitals] on demand. Implemented in `:app` over Android system services
 * (thermal / ActivityManager / BatteryManager) + the recorder's capture state; the interface keeps
 * `:observability` and the God View free of an Android dependency.
 */
fun interface DeviceVitalsReader {
    fun read(): DeviceVitals
}
