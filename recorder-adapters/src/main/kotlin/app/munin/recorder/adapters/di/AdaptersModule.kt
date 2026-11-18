package app.munin.recorder.adapters.di

import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.adapters.DefaultAdapterRegistry
import app.munin.recorder.adapters.GenericHeuristicAdapter
import app.munin.recorder.adapters.InstagramReelsAdapter
import app.munin.recorder.adapters.YouTubeShortsAdapter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AdaptersModule {
    @Binds
    @IntoSet
    abstract fun instagramAdapter(impl: InstagramReelsAdapter): CaptureAdapter

    @Binds
    @IntoSet
    abstract fun youtubeAdapter(impl: YouTubeShortsAdapter): CaptureAdapter

    @Binds
    @IntoSet
    abstract fun genericAdapter(impl: GenericHeuristicAdapter): CaptureAdapter

    @Binds
    @Singleton
    abstract fun adapterRegistry(impl: DefaultAdapterRegistry): AdapterRegistry
}
