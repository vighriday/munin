package app.munin.observability.di

import app.munin.observability.AuditTrail
import app.munin.observability.BatteryDrainCollector
import app.munin.observability.ComputeGate
import app.munin.observability.ObservabilityCenter
import app.munin.observability.PowerBudget
import app.munin.observability.TelemetryBus
import app.munin.observability.ThermalStatusReader
import app.munin.observability.internal.DefaultObservabilityCenter
import app.munin.observability.internal.DefaultTelemetryBus
import app.munin.observability.internal.RoomAuditTrail
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds the observability seams to their implementations. Every subsystem depends only on
 * [TelemetryBus] (to emit) or [ObservabilityCenter]/[AuditTrail] (to read); the concrete
 * types stay `internal`. The center is started once at app launch (see the app module).
 */
@Module
@InstallIn(SingletonComponent::class)
internal interface ObservabilityModule {
    @Binds
    @Singleton
    fun bindTelemetryBus(impl: DefaultTelemetryBus): TelemetryBus

    @Binds
    @Singleton
    fun bindAuditTrail(impl: RoomAuditTrail): AuditTrail

    @Binds
    @Singleton
    fun bindObservabilityCenter(impl: DefaultObservabilityCenter): ObservabilityCenter

    /**
     * The power/thermal envelope. [PowerBudget] used to be provided by the pixel-tier
     * module, which made an unrelated subsystem the owner of an app-wide ledger that the extraction
     * worker also needs; it belongs here, alongside the rest of the health accounting.
     */
    @Module
    @InstallIn(SingletonComponent::class)
    object Providers {
        /** One app-wide ledger, shared by the drain collector, the pixel sampler and the compute gate. */
        @Provides
        @Singleton
        fun powerBudget(): PowerBudget = PowerBudget()

        @Provides
        @Singleton
        fun batteryDrainCollector(budget: PowerBudget): BatteryDrainCollector = BatteryDrainCollector(budget)

        @Provides
        @Singleton
        fun computeGate(
            budget: PowerBudget,
            thermal: ThermalStatusReader,
        ): ComputeGate = ComputeGate(budget, thermal)
    }
}
