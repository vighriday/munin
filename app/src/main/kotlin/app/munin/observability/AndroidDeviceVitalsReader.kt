package app.munin.observability

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.PowerManager
import app.munin.recorder.RecorderRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The `:app` (composition-root) implementation of [DeviceVitalsReader]: reads live device + app
 * vitals from Android system services and the sysfs thermal zones for the God View.
 *
 * Honesty (a God View rule): a metric this device/build does not expose is left `null` (rendered
 * "—"), never faked. Uses only unprivileged reads — thermal via the world-readable
 * `/sys/class/thermal/thermal_zone*` interface, memory via [ActivityManager]/[Debug], throttle status
 * via [PowerManager.getCurrentThermalStatus], capture via the recorder's live state.
 */
@Singleton
class AndroidDeviceVitalsReader
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val recorder: RecorderRepository,
    ) : DeviceVitalsReader {
        private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

        override fun read(): DeviceVitals =
            DeviceVitals(
                cpuTempC = zoneTemp("cpu", "tsens", "mtktscpu"),
                gpuTempC = zoneTemp("gpu"),
                socTempC = zoneTemp("soc", "aoss"),
                batteryTempC = zoneTemp("battery", "batt"),
                throttling = throttling(),
                appPssMb = appPssMb(),
                appJavaHeapMb = javaHeapMb(),
                appNativeHeapMb = (Debug.getNativeHeapAllocatedSize() / BYTES_PER_MB).toInt(),
                deviceRamAvailMb = memInfo().availMem.toMb(),
                deviceRamTotalMb = memInfo().totalMem.toMb(),
                deviceLowMemory = memInfo().lowMemory,
                batteryPct = batteryPct(),
                charging = charging(),
                capturing = recorder.isCapturing.value,
            )

        // --- thermal (sysfs) ---

        /**
         * The temperature (°C) of the first thermal zone whose `type` contains any of [nameHints].
         * Zones expose millidegrees in `temp` and a label in `type`. Returns null if no zone matches
         * or the interface isn't readable on this device.
         */
        private fun zoneTemp(vararg nameHints: String): Float? =
            runCatching {
                val base = File("/sys/class/thermal")
                val zones = base.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
                for (zone in zones) {
                    val type = runCatching { File(zone, "type").readText().trim().lowercase() }.getOrNull() ?: continue
                    if (nameHints.any { type.contains(it) }) {
                        val milli =
                            runCatching { File(zone, "temp").readText().trim().toLong() }.getOrNull() ?: continue
                        // Some zones report °C already, most report milli-°C. Normalize: > 1000 ⇒ milli.
                        val c = if (kotlin.math.abs(milli) > 1000) milli / 1000f else milli.toFloat()
                        if (c > 0f && c < 150f) return c // sane range guard
                    }
                }
                null
            }.getOrNull()

        private fun throttling(): Boolean? =
            runCatching {
                powerManager.currentThermalStatus != PowerManager.THERMAL_STATUS_NONE
            }.getOrNull()

        // --- memory ---

        private fun memInfo(): ActivityManager.MemoryInfo =
            ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }

        private fun appPssMb(): Int? =
            runCatching {
                val info = activityManager.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid())).firstOrNull()
                info?.totalPss?.let { it / KB_PER_MB } // totalPss is in KB
            }.getOrNull()

        private fun javaHeapMb(): Int {
            val rt = Runtime.getRuntime()
            return ((rt.totalMemory() - rt.freeMemory()) / BYTES_PER_MB).toInt()
        }

        // --- battery ---

        private fun batteryPct(): Int? =
            runCatching {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
            }.getOrNull()

        private fun charging(): Boolean? =
            runCatching {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                bm.isCharging
            }.getOrNull()

        private fun Long.toMb(): Int = (this / BYTES_PER_MB).toInt()

        private companion object {
            const val BYTES_PER_MB = 1024L * 1024L
            const val KB_PER_MB = 1024
        }
    }
