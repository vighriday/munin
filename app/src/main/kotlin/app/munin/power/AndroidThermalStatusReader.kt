package app.munin.power

import android.content.Context
import android.os.PowerManager
import app.munin.observability.ThermalStatusReader
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The `:app` [ThermalStatusReader] over `PowerManager.getCurrentThermalStatus`.
 *
 * Throttles at [PowerManager.THERMAL_STATUS_MODERATE] and above. MODERATE is the level at which the OS
 * has begun actively limiting performance, so heavy background work there is doubly wrong: it runs
 * slowly AND adds heat the system is already trying to shed. LIGHT is deliberately allowed — deferring
 * that eagerly would starve extraction on phones that idle warm, which is most budget hardware.
 *
 * Fail-open: an unreadable status reports "not throttling". A device that cannot answer must still do
 * its work rather than defer forever — the battery budget remains as the second, independent brake.
 */
@Singleton
class AndroidThermalStatusReader
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : ThermalStatusReader {
        private val powerManager: PowerManager? =
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        override fun isThrottling(): Boolean =
            runCatching {
                val status = powerManager?.currentThermalStatus ?: return false
                status >= PowerManager.THERMAL_STATUS_MODERATE
            }.getOrDefault(false)
    }
