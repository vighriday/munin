package app.munin.core.ai.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the phone can reach the internet now, and whether that connection costs the user data. */
data class NetworkState(
    val online: Boolean,
    val metered: Boolean,
) {
    companion object {
        val OFFLINE = NetworkState(online = false, metered = false)

        /**
         * Online means the network offers internet and Android validated that it works; a captive portal
         * is not online. Metered unless the network says it isn't, so background work never assumes Wi-Fi.
         */
        fun of(
            hasInternet: Boolean,
            validated: Boolean,
            notMetered: Boolean,
        ): NetworkState = NetworkState(online = hasInternet && validated, metered = !notMetered)
    }
}

/** The phone's current [NetworkState]. */
interface NetworkStateSource {
    val state: StateFlow<NetworkState>
}

/** Follows the default network. Reading the network's state sends nothing anywhere. */
@Singleton
class NetworkStateMonitor
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : NetworkStateSource {
        private val connectivity: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        private val _state = MutableStateFlow(currentState())
        override val state: StateFlow<NetworkState> = _state.asStateFlow()

        private val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) {
                    _state.value = capabilities.toState()
                }

                override fun onLost(network: Network) {
                    _state.value = NetworkState.OFFLINE
                }
            }

        init {
            connectivity?.registerDefaultNetworkCallback(callback)
        }

        private fun currentState(): NetworkState {
            val manager = connectivity ?: return NetworkState.OFFLINE
            val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return NetworkState.OFFLINE
            return capabilities.toState()
        }

        private fun NetworkCapabilities.toState(): NetworkState =
            NetworkState.of(
                hasInternet = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                validated = hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                notMetered = hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            )
    }
