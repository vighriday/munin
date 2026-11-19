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
 * build carries a configuration, and App Check is installed on it before first use. In Sealed mode no
 * cloud app ever exists.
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

        private fun cloudOptions(): FirebaseOptions =
            FirebaseOptions.Builder()
                .setApiKey(config.apiKey)
                .setApplicationId(config.appId)
                .setProjectId(config.projectId)
                .build()
    }
