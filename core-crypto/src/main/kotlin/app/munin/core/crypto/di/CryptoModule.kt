package app.munin.core.crypto.di

import app.munin.core.crypto.AesGcmEncryptor
import app.munin.core.crypto.AndroidKeyVault
import app.munin.core.crypto.BroadcastDeviceUnlockEvents
import app.munin.core.crypto.DeviceLockProbe
import app.munin.core.crypto.DeviceUnlockEvents
import app.munin.core.crypto.Encryptor
import app.munin.core.crypto.KeyVault
import app.munin.core.crypto.KeyguardDeviceLockProbe
import app.munin.core.crypto.KeystorePassphraseProvider
import app.munin.core.crypto.PassphraseProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CryptoModule {
    @Binds
    @Singleton
    abstract fun keyVault(impl: AndroidKeyVault): KeyVault

    @Binds
    @Singleton
    abstract fun encryptor(impl: AesGcmEncryptor): Encryptor

    @Binds
    @Singleton
    abstract fun passphraseProvider(impl: KeystorePassphraseProvider): PassphraseProvider

    @Binds
    @Singleton
    abstract fun deviceLockProbe(impl: KeyguardDeviceLockProbe): DeviceLockProbe

    @Binds
    @Singleton
    abstract fun deviceUnlockEvents(impl: BroadcastDeviceUnlockEvents): DeviceUnlockEvents
}
