package app.munin.core.ai.firebase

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
 * Remote Config itself. Real fetches happen at most once every 12 hours; a call inside that window
 * returns the activated values without touching the network.
 */
class FirebaseRemoteConfigSource
    @Inject
    constructor() : RemoteConfigSource {
        override suspend fun fetch(app: FirebaseApp): AiRemoteValues {
            val config = FirebaseRemoteConfig.getInstance(app)
            val settings =
                FirebaseRemoteConfigSettings.Builder()
                    .setMinimumFetchIntervalInSeconds(FETCH_INTERVAL_SECONDS)
                    .build()
            config.setConfigSettingsAsync(settings).await()
            config.setDefaultsAsync(AiRemoteValues.DEFAULTS.toConfigDefaults()).await()
            config.fetchAndActivate().await()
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
        }
    }
