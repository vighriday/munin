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
 * otherwise. Firebase services that enforce App Check, such as Firebase AI Logic, reject requests
 * without a valid token.
 *
 * Automatic token refresh stays off: a token is fetched only when a request needs one, so App Check
 * never reaches the network on its own schedule, whatever privacy mode the user has chosen since.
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
            FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(factory, TOKEN_AUTO_REFRESH)
        }

        private companion object {
            const val TOKEN_AUTO_REFRESH = false
        }
    }
