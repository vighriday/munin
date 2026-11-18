package app.munin.segmenter.di

import app.munin.segmenter.Segmenter
import app.munin.segmenter.SegmenterConfig
import app.munin.segmenter.internal.DefaultSegmenter
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal interface SegmenterModule {
    @Binds
    @Singleton
    fun bindSegmenter(impl: DefaultSegmenter): Segmenter

    companion object {
        @Provides
        @Singleton
        fun provideConfig(): SegmenterConfig = SegmenterConfig.DEFAULT
    }
}
