package app.munin.core.crypto

import android.app.KeyguardManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reports whether the phone is locked right now. The database key requires an unlocked device, so the
 * vault consults this before touching the Keystore: a locked phone must never be mistaken for a lost key.
 */
fun interface DeviceLockProbe {
    fun isDeviceLocked(): Boolean
}

/** [DeviceLockProbe] over [KeyguardManager.isDeviceLocked]. */
@Singleton
class KeyguardDeviceLockProbe
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : DeviceLockProbe {
        private val keyguard: KeyguardManager? by lazy { context.getSystemService(KeyguardManager::class.java) }

        override fun isDeviceLocked(): Boolean = keyguard?.isDeviceLocked ?: false
    }
