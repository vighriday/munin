package app.munin.core.ai.firebase

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import javax.inject.Inject

/** Installs the App Check provider for an [AppCheckMode] on a Firebase app. */
fun interface AppCheckInstaller {
    fun install(
        app: FirebaseApp,
        mode: AppCheckMode,
    )
}

/**
 * The debug provider for [AppCheckMode.DEBUG], which reads the registered token from the
 * `firebase_app_check_debug_token` string resource when the build carries one, and Play Integrity
 * otherwise. Firebase AI Logic rejects cloud requests without a valid App Check token.
 */
class FirebaseAppCheckInstaller
    @Inject
    constructor() : AppCheckInstaller {
        override fun install(
            app: FirebaseApp,
            mode: AppCheckMode,
        ) {
            val factory =
                when (mode) {
                    AppCheckMode.DEBUG -> DebugAppCheckProviderFactory.getInstance()
                    AppCheckMode.PLAY_INTEGRITY -> PlayIntegrityAppCheckProviderFactory.getInstance()
                }
            FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(factory)
        }
    }
