package app.munin.extractor.di

import android.content.Context
import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmService
import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.internal.DeterministicLlmService
import app.munin.core.ml.internal.GemmaLlmService
import app.munin.core.ml.internal.LadderLlmService
import app.munin.core.ml.internal.UnavailableLlmService
import app.munin.core.ml.provision.AssetModelSource
import app.munin.core.ml.provision.ModelProvisioner
import app.munin.core.ml.provision.StagedModelSource
import app.munin.core.model.DeviceProfile
import app.munin.core.routing.TextSensitivity
import app.munin.extractor.Extractor
import app.munin.extractor.catchup.CatchUpQueue
import app.munin.extractor.catchup.CatchUpStep
import app.munin.extractor.catchup.UpgradeAndTranslate
import app.munin.extractor.classify.KeywordSensitivityClassifier
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.extractor.internal.ExtractorImpl
import app.munin.extractor.internal.RealtimeExtractionSinkImpl
import app.munin.extractor.sample.SampleMemoryAsset
import app.munin.extractor.sample.SampleMemorySource
import app.munin.extractor.sample.SampleReelLoader
import app.munin.extractor.stage.Stage
import app.munin.extractor.translate.CaptionTranslator
import app.munin.extractor.typed.ProductExtractor
import app.munin.extractor.typed.RecipeExtractor
import app.munin.extractor.typed.TypedExtractor
import app.munin.extractor.work.WorkManagerExtractionScheduler
import app.munin.recorder.ExtractionScheduler
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.CardTranslator
import app.munin.vault.CatchUpStatus
import app.munin.vault.SampleReels
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ExtractorModule {
    @Binds
    @Singleton
    abstract fun extractor(impl: ExtractorImpl): Extractor

    @Binds
    @Singleton
    abstract fun extractionScheduler(impl: WorkManagerExtractionScheduler): ExtractionScheduler

    @Binds
    @Singleton
    abstract fun realtimeExtractionSink(impl: RealtimeExtractionSinkImpl): RealtimeExtractionSink

    @Binds
    abstract fun cardTranslator(impl: CaptionTranslator): CardTranslator

    /** Home follows the foreground catch-up. */
    @Binds
    abstract fun catchUpStatus(impl: CatchUpQueue): CatchUpStatus

    @Binds
    abstract fun catchUpStep(impl: UpgradeAndTranslate): CatchUpStep

    /** Onboarding and Settings load and remove the sample reels through the capture spine's pipeline. */
    @Binds
    abstract fun sampleReels(impl: SampleReelLoader): SampleReels

    @Binds
    abstract fun sampleMemorySource(impl: SampleMemoryAsset): SampleMemorySource

    /**
     * On-device sensitivity classifier. Bound to the interface so a model-based classifier can
     * replace the deterministic keyword/pattern pass with no change to [ExtractorImpl].
     */
    @Binds
    @Singleton
    abstract fun sensitivityClassifier(impl: KeywordSensitivityClassifier): SensitivityClassifier

    /** The same classifier, for the AI service in `core-ai`, which doesn't depend on this module. */
    @Binds
    abstract fun textSensitivity(classifier: SensitivityClassifier): TextSensitivity

    @Binds
    @IntoSet
    abstract fun recipeExtractor(impl: RecipeExtractor): TypedExtractor

    @Binds
    @IntoSet
    abstract fun productExtractor(impl: ProductExtractor): TypedExtractor

    /** Declares the (currently empty) Stage multibinding so `Set<Stage>` is injectable. */
    @Multibinds
    abstract fun stages(): Set<Stage>

    /**
     * The background LLM engine, wired as the full **ladder**: the generative
     * [GemmaLlmService] (Gemma on LiteRT-LM) as the primary rung, backed by the deterministic
     * extractive [DeterministicLlmService] fallback. No feature calls it directly: only the Gemma
     * engine in Firebase AI Logic's on-device slot does, so every request goes through hybrid
     * inference, its privacy router and its ledger. Until a Gemma `.task` is provisioned on-device the
     * generative rung reports unavailable and the deterministic rung answers.
     */
    @Module
    @InstallIn(SingletonComponent::class)
    internal object Providers {
        @Provides
        @Singleton
        fun llmService(
            @dagger.hilt.android.qualifiers.ApplicationContext context: Context,
            logger: MuninLogger,
            deviceProfile: DeviceProfile,
        ): LlmService {
            // Tier-select the generative rung (ModelCatalog): MID/HIGH build GemmaLlmService over the
            // tier's `.task` (e2b / e4b, each stamped with its matching model id); LOW runs NO generative
            // model — a 7B-class model thermally throttles to uselessness there — so the primary is the
            // honest UnavailableLlmService and the ladder answers from the deterministic extractive rung.
            val spec = ModelCatalog.mediaPipeLlm(deviceProfile.tier)
            val primary: LlmService =
                if (spec == null) UnavailableLlmService else GemmaLlmService.create(context, logger, spec)
            return LadderLlmService(
                primary = primary,
                fallback = DeterministicLlmService(),
                logger = logger,
            )
        }

        /**
         * The zero-network model provisioner. Sources are tried in order: a **staged**
         * file (`adb push` / MDM / OEM image into the app's external files dir) OVERRIDES the **bundled**
         * APK asset, so a locally-pushed model wins. There is deliberately NO network source here — that
         * is a separate, consent-gated addition. Consumed by [app.munin.extractor.work.ModelProvisioningWorker].
         */
        @Provides
        @Singleton
        fun modelProvisioner(
            @dagger.hilt.android.qualifiers.ApplicationContext context: Context,
            logger: MuninLogger,
        ): ModelProvisioner {
            val modelsDir = File(context.filesDir, "models")
            val stagingDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "model-staging")
            return ModelProvisioner(
                modelsDir = modelsDir,
                sources = listOf(StagedModelSource(stagingDir), AssetModelSource(context)),
                logger = logger,
            )
        }
    }
}
