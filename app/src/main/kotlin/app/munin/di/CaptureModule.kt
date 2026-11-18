package app.munin.di

import app.munin.capture.SettingsCaptureAppPolicy
import app.munin.recorder.CaptureAppPolicy
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds the `:app`-owned capture policy. The per-app capture choice lives in `:core-datastore` and is
 * enforced in `:recorder-adapters`; `:app` (the composition root) is where the two are joined, keeping
 * the recorder free of any settings dependency.
 */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class CaptureModule {
    @Binds
    @Singleton
    abstract fun captureAppPolicy(impl: SettingsCaptureAppPolicy): CaptureAppPolicy
}
