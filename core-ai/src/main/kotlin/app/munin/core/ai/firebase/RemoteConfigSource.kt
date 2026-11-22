package app.munin.core.ai.firebase

import app.munin.core.common.MuninClock
import app.munin.core.routing.AiLedger
import app.munin.core.routing.LedgerEntry
import com.google.firebase.FirebaseApp
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigSettings
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

/** Fetches and reads the AI values from Remote Config for one Firebase app. */
fun interface RemoteConfigSource {
    suspend fun fetch(app: FirebaseApp): AiRemoteValues
}

/**
 * True when Remote Config's own throttle would let a fetch reach the network. A negative [lastFetchMs]
 * is Remote Config's value for a phone that has never fetched.
 */
internal fun remoteFetchDue(
    lastFetchMs: Long,
    nowMs: Long,
    intervalSeconds: Long,
): Boolean = lastFetchMs < 0 || nowMs - lastFetchMs >= intervalSeconds * MILLIS_PER_SECOND

private const val MILLIS_PER_SECOND = 1_000L

/**
 * Remote Config itself. Real fetches happen at most once every 12 hours; a call inside that window
 * returns the activated values without touching the network. A real fetch is listed in the AI ledger
 * first, and one the ledger can't list is skipped, leaving the values already in force.
 */
class FirebaseRemoteConfigSource
    @Inject
    constructor(
        private val ledger: AiLedger,
        private val clock: MuninClock,
    ) : RemoteConfigSource {
        override suspend fun fetch(app: FirebaseApp): AiRemoteValues {
            val config = FirebaseRemoteConfig.getInstance(app)
            val settings =
                FirebaseRemoteConfigSettings.Builder()
                    .setMinimumFetchIntervalInSeconds(FETCH_INTERVAL_SECONDS)
                    .build()
            config.setConfigSettingsAsync(settings).await()
            config.setDefaultsAsync(AiRemoteValues.DEFAULTS.toConfigDefaults()).await()
            val due = remoteFetchDue(config.info.fetchTimeMillis, clock.now().toEpochMilli(), FETCH_INTERVAL_SECONDS)
            if (!due || ledger.record(LedgerEntry.configFetch(REMOTE_CONFIG_HOST)) != null) {
                config.fetchAndActivate().await()
            }
            return AiRemoteValues(
                cloudModel = config.getString(AiRemoteValues.KEY_CLOUD_MODEL),
                chatModel = config.getString(AiRemoteValues.KEY_CHAT_MODEL),
                cloudEnabled = config.getBoolean(AiRemoteValues.KEY_CLOUD_ENABLED),
                nanoEnabled = config.getBoolean(AiRemoteValues.KEY_NANO_ENABLED),
                dailyBudget = config.getLong(AiRemoteValues.KEY_DAILY_BUDGET).toInt(),
                nanoInputTokenBudget = config.getLong(AiRemoteValues.KEY_NANO_INPUT_TOKEN_BUDGET).toInt(),
                gemmaInputTokenBudget = config.getLong(AiRemoteValues.KEY_GEMMA_INPUT_TOKEN_BUDGET).toInt(),
                promptSet = config.getLong(AiRemoteValues.KEY_PROMPT_SET).toInt(),
            )
        }

        private companion object {
            const val FETCH_INTERVAL_SECONDS = 12L * 60 * 60
            const val REMOTE_CONFIG_HOST = "firebaseremoteconfig.googleapis.com"
        }
    }
