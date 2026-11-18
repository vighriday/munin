package app.munin.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.observability.BatteryDrainCollector
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Feeds real battery readings into the [BatteryDrainCollector].
 *
 * **This is what makes the battery budget real.** `BatteryDrainCollector` previously had no production
 * caller at all — only tests — so `PowerBudget`'s ledger was permanently empty and `mayRunHeavyWork`
 * could never return false. The cap existed on paper and was unreachable in practice; any gate built on
 * it would have been decorative. Nothing else in this change matters without this.
 *
 * Uses `ACTION_BATTERY_CHANGED`, which is a **sticky** broadcast: registering returns the current level
 * immediately, so the collector is seeded on the first call rather than waiting for the next change.
 * The receiver is registered for the process lifetime (this is an app-scoped singleton) and is
 * deliberately not unregistered — it is as long-lived as the accounting it feeds.
 */
@Singleton
class BatteryLevelMonitor
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val collector: BatteryDrainCollector,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) {
        private val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    intent?.let(::record)
                }
            }

        fun start() {
            try {
                // The sticky broadcast's current value is returned right here, seeding the collector.
                val sticky = context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                sticky?.let(::record)
            } catch (e: Exception) {
                // Battery accounting is a guard rail, not a feature — losing it must never break launch.
                logger.e(TAG, "failed to register battery monitor; budget accounting is degraded", e)
            }
        }

        private fun record(intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            // Scale is not always 100 (some OEMs report 255), so normalize rather than assuming.
            if (level < 0 || scale <= 0) return
            val percent = (level * 100) / scale
            collector.onBatteryLevel(percent, clock.now().toEpochMilli())
        }

        private companion object {
            const val TAG = "BatteryLevelMonitor"
        }
    }
