package app.munin.core.ai.inference

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Binds the hybrid inference service's Firebase-backed parts. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class InferenceModule {
    @Binds
    abstract fun modelHandles(impl: FirebaseModelHandles): ModelHandles

    @Binds
    abstract fun inferenceSettings(impl: AppInferenceSettings): InferenceSettings

    @Binds
    abstract fun inferenceRunner(impl: HybridInference): InferenceRunner

    @Module
    @InstallIn(SingletonComponent::class)
    internal object Providers {
        /** Read from the asset Gradle exposes from `shared/prompts`, on first use. */
        @Provides
        @Singleton
        fun taskSpecs(
            @ApplicationContext context: Context,
        ): TaskSpecs = TaskSpecs.parse(context.assets.open(TaskSpecs.ASSET_NAME).bufferedReader().use { it.readText() })
    }
}
