package app.munin.recorder.di

import app.munin.recorder.RecorderRepository
import app.munin.recorder.internal.CaptureController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class RecorderModule {
    @Binds
    @Singleton
    abstract fun recorderRepository(impl: CaptureController): RecorderRepository
}
