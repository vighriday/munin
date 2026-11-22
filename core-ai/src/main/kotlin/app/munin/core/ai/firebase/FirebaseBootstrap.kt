package app.munin.core.ai.firebase

import android.content.Context
import app.munin.core.routing.PrivacyMode
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Initializes Firebase by hand. The manifest removes Firebase's own startup provider, so nothing starts
 * on its own: the real project's app is created only when the privacy mode allows the cloud and the
 * build carries a configuration, and App Check is installed on it before first use. Choosing Sealed
 * mode deletes it again ([releaseCloudApp]), so in Sealed mode no cloud app exists.
 */
@Singleton
class FirebaseBootstrap
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val config: FirebaseProjectConfig,
        private val appCheckMode: AppCheckMode,
        private val appCheckInstaller: AppCheckInstaller,
    ) {
        private val lock = Any()

        /** Whether this build carries a Firebase project at all. */
        val cloudConfigured: Boolean get() = config.isConfigured

        /** The real project, or null in Sealed mode and in a build without a configuration. */
        fun cloudAppOrNull(mode: PrivacyMode): FirebaseApp? {
            if (mode == PrivacyMode.SEALED || !config.isConfigured) return null
            return synchronized(lock) {
                FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
                    ?: FirebaseApp.initializeApp(context, cloudOptions(), FirebaseApp.DEFAULT_APP_NAME)
                        .also { appCheckInstaller.install(it, appCheckMode) }
            }
        }

        /**
         * The app behind every on-device model. Its options are placeholders, because nothing on it ever
         * reaches a server, so even Sealed mode can call Firebase AI Logic.
         */
        fun sealedApp(): FirebaseApp =
            synchronized(lock) {
                FirebaseApp.getApps(context).firstOrNull { it.name == SEALED_APP_NAME }
                    ?: FirebaseApp.initializeApp(context, sealedOptions(), SEALED_APP_NAME)
            }

        /**
         * Deletes the cloud app, if one exists, with every Firebase component attached to it. Called when
         * the user chooses Sealed mode; a later [cloudAppOrNull] outside Sealed mode creates a fresh one.
         */
        fun releaseCloudApp() {
            synchronized(lock) {
                FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }?.delete()
            }
        }

        private fun cloudOptions(): FirebaseOptions =
            FirebaseOptions.Builder()
                .setApiKey(config.apiKey)
                .setApplicationId(config.appId)
                .setProjectId(config.projectId)
                .build()

        private fun sealedOptions(): FirebaseOptions =
            FirebaseOptions.Builder()
                .setApiKey(SEALED_APP_NAME)
                .setApplicationId(SEALED_APP_ID)
                .setProjectId(SEALED_APP_NAME)
                .build()

        companion object {
            const val SEALED_APP_NAME = "munin-sealed"
            private const val SEALED_APP_ID = "1:000000000000:android:0000000000000000"
        }
    }
