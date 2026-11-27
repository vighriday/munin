package app.munin.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.munin.core.routing.PrivacyMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Typed access to app settings, feature flags, onboarding state, and per-app
 * capture opt-ins. Backed by Preferences DataStore. Capture is **off by default** —
 * it only runs after explicit user opt-in (privacy posture).
 */
@Singleton
class SettingsDataStore
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
    ) {
        val captureEnabled: Flow<Boolean> = dataStore.data.map { it[CAPTURE_ENABLED] ?: false }
        val onboardingComplete: Flow<Boolean> = dataStore.data.map { it[ONBOARDING_COMPLETE] ?: false }

        /**
         * The [app.munin.core.model.SourceApp] names the user has explicitly turned OFF for capture.
         *
         * Stored as the DISABLED set, not the enabled one, so the state is unambiguous: empty means
         * "nothing turned off" (every supported app is captured, the correct default), and turning every
         * app off is representable. An enabled-set would make "not yet configured" and "user disabled
         * everything" the same empty value — the toggles would snap back on. Enforced for real at the
         * single capture choke point ([app.munin.recorder.AdapterRegistry.adapterFor]), never in UI only.
         */
        val disabledSourceApps: Flow<Set<String>> = dataStore.data.map { it[DISABLED_SOURCE_APPS] ?: emptySet() }

        /** App-lock (biometric / device-credential) gate on vault access. Off by default. */
        val appLockEnabled: Flow<Boolean> = dataStore.data.map { it[APP_LOCK_ENABLED] ?: false }

        /**
         * Whether Munin's window may be captured by screenshots and screen recording. **Off by default**:
         * every screen shows vault content, so the window stays `FLAG_SECURE` unless the user turns this on,
         * for example to film a demo. A missing value never allows capture.
         */
        val screenCaptureAllowed: Flow<Boolean> = dataStore.data.map { it[SCREEN_CAPTURE_ALLOWED] ?: false }

        /**
         * Consent for the on-device PersonalContextApi: whether another on-device surface may
         * query the user's derived-only context. Off by default — the API returns nothing until the
         * user explicitly opts in. Even when on, only derived facts are ever exposed, never raw content.
         */
        val personalContextExportEnabled: Flow<Boolean> =
            dataStore.data.map { it[PERSONAL_CONTEXT_EXPORT_ENABLED] ?: false }

        /**
         * How many days of memories to keep, or null for "keep everything".
         *
         * **Defaults to keeping everything, and that default is load-bearing.** A retention policy
         * deletes the user's data on a timer with no further prompt, which makes it the most
         * destructive setting in the app; it may only ever run because someone chose it. Absent means
         * absent — a missing or unrecognised value is treated as "keep everything", never as zero.
         */
        val retentionDays: Flow<Int?> =
            dataStore.data.map { prefs -> prefs[RETENTION_DAYS]?.takeIf { it > 0 } }

        /**
         * How far AI requests may reach (see [PrivacyMode]). **Sealed until the user chooses otherwise**:
         * a missing or unrecognised value never opens the network, so cloud AI starts only after an
         * explicit choice.
         */
        val privacyMode: Flow<PrivacyMode> =
            dataStore.data.map { prefs ->
                PrivacyMode.entries.firstOrNull { it.name == prefs[PRIVACY_MODE] } ?: PrivacyMode.SEALED
            }

        /** Whether the large model download may use mobile data. Off until the user turns it on. */
        val modelDownloadOnMobileData: Flow<Boolean> =
            dataStore.data.map { it[MODEL_DOWNLOAD_ON_MOBILE_DATA] ?: false }

        suspend fun setCaptureEnabled(enabled: Boolean) {
            dataStore.edit { it[CAPTURE_ENABLED] = enabled }
        }

        suspend fun setOnboardingComplete(complete: Boolean) {
            dataStore.edit { it[ONBOARDING_COMPLETE] = complete }
        }

        suspend fun setDisabledSourceApps(apps: Set<String>) {
            dataStore.edit { it[DISABLED_SOURCE_APPS] = apps }
        }

        /** Turn capture for one source app on/off, preserving the other apps' choices. */
        suspend fun setSourceAppEnabled(
            app: String,
            enabled: Boolean,
        ) {
            dataStore.edit { prefs ->
                val current = prefs[DISABLED_SOURCE_APPS] ?: emptySet()
                prefs[DISABLED_SOURCE_APPS] = if (enabled) current - app else current + app
            }
        }

        suspend fun setAppLockEnabled(enabled: Boolean) {
            dataStore.edit { it[APP_LOCK_ENABLED] = enabled }
        }

        suspend fun setScreenCaptureAllowed(allowed: Boolean) {
            dataStore.edit { it[SCREEN_CAPTURE_ALLOWED] = allowed }
        }

        /** Set the retention window in days, or null to keep everything. */
        suspend fun setRetentionDays(days: Int?) {
            dataStore.edit { prefs ->
                if (days == null || days <= 0) prefs.remove(RETENTION_DAYS) else prefs[RETENTION_DAYS] = days
            }
        }

        suspend fun setPersonalContextExportEnabled(enabled: Boolean) {
            dataStore.edit { it[PERSONAL_CONTEXT_EXPORT_ENABLED] = enabled }
        }

        suspend fun setPrivacyMode(mode: PrivacyMode) {
            dataStore.edit { it[PRIVACY_MODE] = mode.name }
        }

        suspend fun setModelDownloadOnMobileData(allowed: Boolean) {
            dataStore.edit { it[MODEL_DOWNLOAD_ON_MOBILE_DATA] = allowed }
        }

        /** How many cloud AI requests were counted on [day], an ISO date. Another day's count is zero. */
        suspend fun cloudRequestsOn(day: String): Int = dataStore.data.first().cloudRequestsOn(day)

        /**
         * Counts one cloud AI request on [day] unless [limit] is already reached, in one atomic write, so
         * concurrent requests can't overrun the budget and the count survives the process dying. Returns
         * whether the request was counted.
         */
        suspend fun reserveCloudRequest(
            day: String,
            limit: Int,
        ): Boolean {
            var reserved = false
            dataStore.edit { prefs ->
                val used = prefs.cloudRequestsOn(day)
                reserved = used < limit
                if (reserved) {
                    prefs[CLOUD_BUDGET_DAY] = day
                    prefs[CLOUD_BUDGET_USED] = used + 1
                }
            }
            return reserved
        }

        /** Gives back one request counted on [day], for a call that stayed on the phone after all. */
        suspend fun releaseCloudRequest(day: String) {
            dataStore.edit { prefs ->
                val used = prefs.cloudRequestsOn(day)
                if (prefs[CLOUD_BUDGET_DAY] == day && used > 0) prefs[CLOUD_BUDGET_USED] = used - 1
            }
        }

        private fun Preferences.cloudRequestsOn(day: String): Int =
            if (this[CLOUD_BUDGET_DAY] == day) this[CLOUD_BUDGET_USED] ?: 0 else 0

        private companion object {
            val CLOUD_BUDGET_DAY = stringPreferencesKey("cloud_budget_day")
            val CLOUD_BUDGET_USED = intPreferencesKey("cloud_budget_used")
            val CAPTURE_ENABLED = booleanPreferencesKey("capture_enabled")
            val ONBOARDING_COMPLETE = booleanPreferencesKey("onboarding_complete")
            val DISABLED_SOURCE_APPS = stringSetPreferencesKey("disabled_source_apps")
            val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
            val SCREEN_CAPTURE_ALLOWED = booleanPreferencesKey("screen_capture_allowed")
            val PERSONAL_CONTEXT_EXPORT_ENABLED = booleanPreferencesKey("personal_context_export_enabled")
            val RETENTION_DAYS = intPreferencesKey("retention_days")
            val PRIVACY_MODE = stringPreferencesKey("privacy_mode")
            val MODEL_DOWNLOAD_ON_MOBILE_DATA = booleanPreferencesKey("model_download_on_mobile_data")
        }
    }
