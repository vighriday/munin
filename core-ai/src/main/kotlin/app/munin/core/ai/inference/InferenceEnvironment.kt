package app.munin.core.ai.inference

import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.ai.firebase.FirebaseBootstrap
import app.munin.core.ai.firebase.RemoteSettings
import app.munin.core.ai.net.NetworkStateSource
import app.munin.core.ai.ondevice.OnDeviceEngineStates
import app.munin.core.common.MuninClock
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.routing.DeviceState
import app.munin.core.routing.PrivacyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** What the phone can do for an AI request right now. */
interface DeviceStateProvider {
    suspend fun current(): DeviceState
}

/** The live state: which on-device engines are ready, whether Munin is on screen, and the network. */
@Singleton
class BridgeDeviceStateProvider
    @Inject
    constructor(
        private val engines: OnDeviceEngineStates,
        private val network: NetworkStateSource,
    ) : DeviceStateProvider {
        override suspend fun current(): DeviceState {
            val connection = network.state.value
            return DeviceState(
                nano = engines.nanoAvailability(),
                gemma = engines.gemmaAvailability(),
                foreground = engines.isForeground,
                online = connection.online,
                metered = connection.metered,
            )
        }
    }

/** The settings an AI request is routed by. */
internal interface InferenceSettings {
    val cloudConfigured: Boolean

    suspend fun mode(): PrivacyMode

    fun remote(): AiRemoteValues
}

@Singleton
internal class AppInferenceSettings
    @Inject
    constructor(
        private val bootstrap: FirebaseBootstrap,
        private val settings: SettingsDataStore,
        private val remoteSettings: RemoteSettings,
    ) : InferenceSettings {
        override val cloudConfigured: Boolean get() = bootstrap.cloudConfigured

        override suspend fun mode(): PrivacyMode = settings.privacyMode.first()

        override fun remote(): AiRemoteValues = remoteSettings.values.value
    }

/**
 * The day's allowance of cloud requests, from `ai_cloud_daily_budget`. The count is written to disk
 * before a request is made, so it survives the process dying, and a day's count ends at local midnight.
 * If the count can't be read or written, no cloud request is allowed.
 */
@Singleton
class CloudBudget
    @Inject
    internal constructor(
        private val store: SettingsDataStore,
        private val settings: InferenceSettings,
        private val clock: MuninClock,
    ) {
        /** One counted request, given back if it turns out to have stayed on the phone. */
        class Reservation internal constructor(
            internal val day: String,
        )

        /** How many cloud requests are left today. */
        suspend fun left(): Int =
            try {
                (settings.remote().dailyBudget - store.cloudRequestsOn(today())).coerceAtLeast(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                0
            }

        /** Counts one request, or returns null if today's budget is spent. */
        suspend fun tryReserve(): Reservation? {
            val day = today()
            return try {
                if (store.reserveCloudRequest(day, settings.remote().dailyBudget)) Reservation(day) else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                null
            }
        }

        /** Gives a counted request back. Failing to is harmless: the count only errs high. */
        suspend fun release(reservation: Reservation) {
            try {
                store.releaseCloudRequest(reservation.day)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Unit
            }
        }

        private fun today(): String = clock.now().atZone(ZoneId.systemDefault()).toLocalDate().toString()
    }
