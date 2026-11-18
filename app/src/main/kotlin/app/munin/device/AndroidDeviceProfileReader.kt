package app.munin.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.munin.core.model.DeviceCapability
import app.munin.core.model.DeviceProfile
import app.munin.core.model.DeviceTier
import app.munin.core.model.DeviceTierClassifier
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The `:app` (composition-root) [DeviceProfile]: reads this device's real hardware capability from
 * Android system services once, then derives the model [tier]. Lives in `:app` so `:core-model` and
 * `:core-ml` stay Android-service-free (mirrors [app.munin.observability.AndroidDeviceVitalsReader]).
 *
 * Read once and cached ([lazy]): total RAM, the OS low-RAM flag, and the ABI set are fixed for the
 * process lifetime, and the resulting tier gates model loading on a hot path — re-reading system
 * services per query would be pure waste. Every read is wrapped so a manufacturer quirk degrades the
 * signal safely DOWNWARD (toward LOW) instead of crashing capture.
 */
@Singleton
class AndroidDeviceProfileReader
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : DeviceProfile {
        override val capability: DeviceCapability by lazy { readCapability() }
        override val tier: DeviceTier by lazy { DeviceTierClassifier.classify(capability) }

        private fun readCapability(): DeviceCapability {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mem =
                runCatching {
                    ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
                }.getOrNull()
            return DeviceCapability(
                // A missing/zero total drops to 0 ⇒ below the MID floor ⇒ LOW. Fail-safe downward.
                totalRamMb = ((mem?.totalMem ?: 0L) / BYTES_PER_MB).toInt(),
                // Unknown ⇒ treat as constrained (true) so an unreadable signal never over-promotes.
                isLowRamDevice = runCatching { am?.isLowRamDevice ?: true }.getOrDefault(true),
                // 64-bit iff the platform exposes any 64-bit ABI (arm64-v8a / x86_64).
                is64Bit = Build.SUPPORTED_64_BIT_ABIS?.isNotEmpty() == true,
            )
        }

        private companion object {
            const val BYTES_PER_MB = 1024L * 1024L
        }
    }
