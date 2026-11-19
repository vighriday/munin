package app.munin.core.crypto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Emits once each time the user unlocks the phone. [VaultGate] waits on it to open the vault. */
fun interface DeviceUnlockEvents {
    fun events(): Flow<Unit>
}

/** [DeviceUnlockEvents] over the system's `ACTION_USER_PRESENT` broadcast. */
@Singleton
class BroadcastDeviceUnlockEvents
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : DeviceUnlockEvents {
        override fun events(): Flow<Unit> =
            callbackFlow {
                val receiver =
                    object : BroadcastReceiver() {
                        override fun onReceive(
                            context: Context?,
                            intent: Intent?,
                        ) {
                            if (intent?.action == Intent.ACTION_USER_PRESENT) trySend(Unit)
                        }
                    }
                // ACTION_USER_PRESENT is a protected system broadcast, so no export flag is needed;
                // the same pattern as the screen-off receiver in VaultLockController.
                context.registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_PRESENT))
                awaitClose { context.unregisterReceiver(receiver) }
            }
    }
