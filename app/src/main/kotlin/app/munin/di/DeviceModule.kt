package app.munin.di

import app.munin.core.model.DeviceProfile
import app.munin.device.AndroidDeviceProfileReader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds the `:app`-owned [DeviceProfile] (device capability + model tier), which needs Android system
 * services and so lives at the composition root — the ML providers in `:vault`/`:extractor` inject it
 * to pick which model variant loads per device (`ModelCatalog`).
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class DeviceModule {
    @Binds
    @Singleton
    abstract fun deviceProfile(impl: AndroidDeviceProfileReader): DeviceProfile
}
