package app.munin.vault.di

import android.content.Context
import app.munin.core.common.MuninLogger
import app.munin.core.ml.EmbeddingModel
import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.VisionEmbedder
import app.munin.core.ml.internal.EmbeddingGemmaModel
import app.munin.core.ml.internal.MediaPipeVisionEmbedder
import app.munin.core.ml.internal.UnavailableEmbeddingModel
import app.munin.core.model.DeviceProfile
import app.munin.core.routing.AiLedger
import app.munin.vault.BackupService
import app.munin.vault.CaptionTranslations
import app.munin.vault.CardWriter
import app.munin.vault.Embedder
import app.munin.vault.ExcludedContentScrubber
import app.munin.vault.FlightLog
import app.munin.vault.GraphRepository
import app.munin.vault.IngestionQueue
import app.munin.vault.KnowledgeRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.ModelRereads
import app.munin.vault.PersonalContextApi
import app.munin.vault.RetentionEngine
import app.munin.vault.RevisitQueue
import app.munin.vault.SessionRepository
import app.munin.vault.SourceAppContents
import app.munin.vault.TopicTally
import app.munin.vault.VaultHealth
import app.munin.vault.VectorIndex
import app.munin.vault.VisionVectorIndex
import app.munin.vault.WatchSpanRepository
import app.munin.vault.internal.AiLedgerImpl
import app.munin.vault.internal.CaptionTranslationsImpl
import app.munin.vault.internal.CardWriterImpl
import app.munin.vault.internal.ExcludedContentScrubberImpl
import app.munin.vault.internal.FlightLogImpl
import app.munin.vault.internal.GemmaEmbedder
import app.munin.vault.internal.GraphRepositoryImpl
import app.munin.vault.internal.IngestionQueueImpl
import app.munin.vault.internal.KnowledgeRepositoryImpl
import app.munin.vault.internal.MemoryRepositoryImpl
import app.munin.vault.internal.ModelRereadsImpl
import app.munin.vault.internal.PersonalContextApiImpl
import app.munin.vault.internal.RetentionEngineImpl
import app.munin.vault.internal.RevisitQueueImpl
import app.munin.vault.internal.SessionRepositoryImpl
import app.munin.vault.internal.SourceAppContentsImpl
import app.munin.vault.internal.TopicTallyImpl
import app.munin.vault.internal.VaultHealthImpl
import app.munin.vault.internal.VectorIndexImpl
import app.munin.vault.internal.VisionVectorIndexImpl
import app.munin.vault.internal.WatchSpanRepositoryImpl
import app.munin.vault.internal.backup.BackupServiceImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class VaultModule {
    @Binds
    @Singleton
    abstract fun memoryRepository(impl: MemoryRepositoryImpl): MemoryRepository

    @Binds
    @Singleton
    abstract fun vaultHealth(impl: VaultHealthImpl): VaultHealth

    @Binds
    @Singleton
    abstract fun watchSpanRepository(impl: WatchSpanRepositoryImpl): WatchSpanRepository

    @Binds
    @Singleton
    abstract fun sourceAppContents(impl: SourceAppContentsImpl): SourceAppContents

    @Binds
    abstract fun modelRereads(impl: ModelRereadsImpl): ModelRereads

    @Binds
    @Singleton
    abstract fun ingestionQueue(impl: IngestionQueueImpl): IngestionQueue

    @Binds
    abstract fun captionTranslations(impl: CaptionTranslationsImpl): CaptionTranslations

    @Binds
    @Singleton
    abstract fun retentionEngine(impl: RetentionEngineImpl): RetentionEngine

    @Binds
    @Singleton
    abstract fun excludedContentScrubber(impl: ExcludedContentScrubberImpl): ExcludedContentScrubber

    @Binds
    @Singleton
    abstract fun vectorIndex(impl: VectorIndexImpl): VectorIndex

    @Binds
    @Singleton
    abstract fun visionVectorIndex(impl: VisionVectorIndexImpl): VisionVectorIndex

    @Binds
    @Singleton
    abstract fun cardWriter(impl: CardWriterImpl): CardWriter

    /** The record of every AI call and of everything that left the phone. */
    @Binds
    @Singleton
    abstract fun aiLedger(impl: AiLedgerImpl): AiLedger

    /** Reads that record back for the Flights screen. */
    @Binds
    @Singleton
    abstract fun flightLog(impl: FlightLogImpl): FlightLog

    /** Counts stored topics across a set of memories, for the Mirror. */
    @Binds
    @Singleton
    abstract fun topicTally(impl: TopicTallyImpl): TopicTally

    /** Encrypted export/restore of the memory corpus. */
    @Binds
    @Singleton
    abstract fun backupService(impl: BackupServiceImpl): BackupService

    @Binds
    @Singleton
    abstract fun revisitQueue(impl: RevisitQueueImpl): RevisitQueue

    @Binds
    @Singleton
    abstract fun sessionRepository(impl: SessionRepositoryImpl): SessionRepository

    @Binds
    @Singleton
    abstract fun graphRepository(impl: GraphRepositoryImpl): GraphRepository

    @Binds
    @Singleton
    abstract fun knowledgeRepository(impl: KnowledgeRepositoryImpl): KnowledgeRepository

    /**
     * The consented derived-only context surface. The [ExportConsent] gate it depends on
     * is bound in `:app` over the off-by-default `personal_context_export_enabled` setting.
     */
    @Binds
    @Singleton
    abstract fun personalContextApi(impl: PersonalContextApiImpl): PersonalContextApi

    /**
     * The production embedder is [GemmaEmbedder] — real EmbeddingGemma with a deterministic
     * bag-of-words fallback. It degrades to the stub automatically when
     * the on-device model isn't present, so this is safe to bind before the model is provisioned.
     */
    @Binds
    @Singleton
    abstract fun embedder(impl: GemmaEmbedder): Embedder

    /** Concrete construction of the `:core-ml` EmbeddingGemma model (needs Context + logger). */
    @Module
    @InstallIn(SingletonComponent::class)
    internal object Providers {
        @Provides
        @Singleton
        fun embeddingModel(
            @ApplicationContext context: Context,
            logger: MuninLogger,
            deviceProfile: DeviceProfile,
        ): EmbeddingModel {
            // Tier-select the embedder (ModelCatalog): MID/HIGH load EmbeddingGemma over the tier's
            // `.task`; LOW gets the honest no-op so GemmaEmbedder uses its deterministic bag-of-words
            // rung without probing storage for a file that is never provisioned for a LOW device.
            // Either way GemmaEmbedder degrades safely until the model lands — safe to bind now.
            val spec = ModelCatalog.textEmbedder(deviceProfile.tier)
            return if (spec == null) {
                UnavailableEmbeddingModel
            } else {
                EmbeddingGemmaModel(context, logger, spec.fileName)
            }
        }

        /**
         * The `:core-ml` 512-d MediaPipe vision embedder (needs Context + logger). Degrades to a
         * ModelUnavailableException when the model file isn't provisioned, which the caller handles
         * as "skip the vision index for this frame" — capture never crashes.
         */
        @Provides
        @Singleton
        fun visionEmbedder(
            @ApplicationContext context: Context,
            logger: MuninLogger,
        ): VisionEmbedder = MediaPipeVisionEmbedder.create(context, logger)
    }
}
