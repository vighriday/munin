package app.munin.di

import app.munin.BuildConfig
import app.munin.core.ai.firebase.AppCheckMode
import app.munin.core.ai.firebase.FirebaseProjectConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * The Firebase project and App Check mode this build was made with. Both are build inputs (see
 * `app/build.gradle.kts`), so the composition root provides them and no library reads build secrets.
 */
@Module
@InstallIn(SingletonComponent::class)
object FirebaseConfigModule {
    @Provides
    fun firebaseProjectConfig(): FirebaseProjectConfig =
        FirebaseProjectConfig(
            apiKey = BuildConfig.FIREBASE_API_KEY,
            appId = BuildConfig.FIREBASE_APP_ID,
            projectId = BuildConfig.FIREBASE_PROJECT_ID,
        )

    @Provides
    fun appCheckMode(): AppCheckMode = AppCheckMode.valueOf(BuildConfig.APP_CHECK_MODE)
}
