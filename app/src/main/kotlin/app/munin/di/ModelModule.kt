package app.munin.di

import app.munin.core.ml.provision.DefaultModelInstaller
import app.munin.core.ml.provision.ModelInstaller
import app.munin.core.ml.provision.ModelProvisioner
import app.munin.core.model.DeviceProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Wires the user-facing model installer: the user supplies a model file through the system picker, and
 * this joins the tier decision ([DeviceProfile]) to the verified installer ([ModelProvisioner]) at the
 * composition root.
 */
@Module
@InstallIn(SingletonComponent::class)
object ModelModule {
    @Provides
    @Singleton
    fun modelInstaller(
        provisioner: ModelProvisioner,
        deviceProfile: DeviceProfile,
    ): ModelInstaller = DefaultModelInstaller(provisioner, deviceProfile)
}
