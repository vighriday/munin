package app.munin.core.ai.firebase

import app.munin.core.ai.net.NetworkStateSource
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.routing.PrivacyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** What one attempt to refresh the AI values did. */
enum class FetchOutcome {
    FETCHED,

    /** Sealed mode: Remote Config is never contacted. */
    SKIPPED_SEALED,

    /** This build carries no Firebase project. */
    NOT_CONFIGURED,
    OFFLINE,
    FAILED,
}

/**
 * The AI values Munin runs with: the compiled-in defaults until a fetch succeeds, then what Remote Config
 * served. Fetches happen only outside Sealed mode, in a build with a Firebase project, while online.
 */
@Singleton
class RemoteSettings
    @Inject
    constructor(
        private val bootstrap: FirebaseBootstrap,
        private val settings: SettingsDataStore,
        private val network: NetworkStateSource,
        private val source: RemoteConfigSource,
        private val logger: MuninLogger,
    ) {
        private val _values = MutableStateFlow(AiRemoteValues.DEFAULTS)
        val values: StateFlow<AiRemoteValues> = _values.asStateFlow()

        /** Never throws: any failure keeps the values already in force (the defaults until a fetch succeeds). */
        suspend fun fetchIfAllowed(): FetchOutcome =
            try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(TAG, "Remote Config fetch failed", e)
                FetchOutcome.FAILED
            }

        private suspend fun fetch(): FetchOutcome {
            val mode = settings.privacyMode.first()
            if (mode == PrivacyMode.SEALED) return FetchOutcome.SKIPPED_SEALED
            val app = bootstrap.cloudAppOrNull(mode) ?: return FetchOutcome.NOT_CONFIGURED
            if (!network.state.value.online) return FetchOutcome.OFFLINE
            _values.value = source.fetch(app).sanitized()
            return FetchOutcome.FETCHED
        }

        /**
         * Follows the privacy mode for the life of the process. Whenever the cloud is allowed and the phone
         * is online, it fetches; Remote Config throttles real fetches to one every 12 hours. When the user
         * chooses Sealed, it cancels a fetch in flight and deletes the cloud app, so nothing of Firebase
         * keeps running. A settings read failure ends this rather than the process; the values in force
         * stay.
         */
        suspend fun followPrivacyMode() {
            combine(settings.privacyMode, network.state) { mode, net -> mode to net.online }
                .distinctUntilChanged()
                .catch { e -> logger.w(TAG, "Privacy mode tracking stopped", e) }
                .collectLatest { (mode, online) ->
                    when {
                        mode == PrivacyMode.SEALED -> releaseCloudApp()
                        online -> fetchIfAllowed()
                    }
                }
        }

        private fun releaseCloudApp() {
            try {
                bootstrap.releaseCloudApp()
            } catch (e: Exception) {
                logger.w(TAG, "Cloud app shutdown failed", e)
            }
        }

        private companion object {
            const val TAG = "RemoteSettings"
        }
    }
