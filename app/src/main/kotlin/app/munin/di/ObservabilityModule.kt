package app.munin.di

import app.munin.observability.AndroidDeviceVitalsReader
import app.munin.observability.DeviceVitalsReader
import app.munin.observability.ThermalStatusReader
import app.munin.power.AndroidThermalStatusReader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds `:app`-level observability implementations that need Android system services — currently the
 * [DeviceVitalsReader] (thermal / memory / battery), which `:app` owns as the composition root so the
 * `:observability` and God View modules stay Android-service-free.
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class ObservabilityModule {
    @Binds
    abstract fun deviceVitalsReader(impl: AndroidDeviceVitalsReader): DeviceVitalsReader

    /** The thermal port the compute gate consults before running heavy work. */
    @Binds
    @Singleton
    abstract fun thermalStatusReader(impl: AndroidThermalStatusReader): ThermalStatusReader
}
