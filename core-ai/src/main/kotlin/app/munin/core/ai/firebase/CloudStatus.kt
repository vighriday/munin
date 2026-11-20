package app.munin.core.ai.firebase

import app.munin.core.datastore.SettingsDataStore
import app.munin.core.routing.PrivacyMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** Whether cloud AI is available right now, and if not, why. */
sealed interface CloudStatus {
    /** This build carries no Firebase project, so the app runs fully on the device. */
    data object NotConfigured : CloudStatus

    /** The user chose Sealed mode: nothing leaves the phone. */
    data object OffInSealedMode : CloudStatus

    /** The Remote Config kill switch turned the cloud off. */
    data object SwitchedOffRemotely : CloudStatus

    data class Ready(
        val model: String,
    ) : CloudStatus

    companion object {
        fun of(
            configured: Boolean,
            mode: PrivacyMode,
            values: AiRemoteValues,
        ): CloudStatus =
            when {
                !configured -> NotConfigured
                mode == PrivacyMode.SEALED -> OffInSealedMode
                !values.cloudEnabled -> SwitchedOffRemotely
                else -> Ready(values.cloudModel)
            }
    }
}

/** The cloud's status as the privacy mode, the build and Remote Config make it. */
@Singleton
class CloudStatusProvider
    @Inject
    constructor(
        bootstrap: FirebaseBootstrap,
        settings: SettingsDataStore,
        remoteSettings: RemoteSettings,
    ) {
        val status: Flow<CloudStatus> =
            combine(settings.privacyMode, remoteSettings.values) { mode, values ->
                CloudStatus.of(bootstrap.cloudConfigured, mode, values)
            }
    }
