package app.munin.recorder.projection.di

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.database.dao.MediaSignalDao
import app.munin.core.ml.OcrEngine
import app.munin.core.ml.internal.MlKitOcrEngine
import app.munin.observability.PowerBudget
import app.munin.recorder.projection.ProjectionController
import app.munin.recorder.projection.internal.DefaultProjectionController
import app.munin.recorder.projection.internal.FramePipeline
import app.munin.recorder.projection.internal.FrameSampler
import app.munin.vault.VisionVectorIndex
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ProjectionModule {
    @Binds
    @Singleton
    abstract fun projectionController(impl: DefaultProjectionController): ProjectionController

    @Module
    @InstallIn(SingletonComponent::class)
    internal object Providers {
        @Provides
        @Singleton
        fun ocrEngine(
            dispatchers: DispatcherProvider,
            logger: MuninLogger,
        ): OcrEngine = MlKitOcrEngine(dispatchers, logger)

        @Provides
        @Singleton
        fun framePipeline(
            ocr: OcrEngine,
            visionIndex: VisionVectorIndex,
            mediaSignalDao: MediaSignalDao,
            dispatchers: DispatcherProvider,
            clock: MuninClock,
            logger: MuninLogger,
        ): FramePipeline = FramePipeline(ocr, visionIndex, mediaSignalDao, dispatchers, clock, logger)

        // PowerBudget now comes from :observability — one ledger shared by the drain
        // collector, this sampler and the extraction compute gate, owned by the module that accounts it.

        @Provides
        @Singleton
        fun frameSampler(
            powerBudget: PowerBudget,
            clock: MuninClock,
        ): FrameSampler = FrameSampler(powerBudget, clock)
    }
}
