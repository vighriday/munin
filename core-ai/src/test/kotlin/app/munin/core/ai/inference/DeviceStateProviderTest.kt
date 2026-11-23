package app.munin.core.ai.inference

import app.munin.core.ai.net.NetworkState
import app.munin.core.ai.net.NetworkStateSource
import app.munin.core.ai.ondevice.OnDeviceEngineStates
import app.munin.core.routing.DeviceState
import app.munin.core.routing.EngineAvailability
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DeviceStateProviderTest {
    private var nano = EngineAvailability.READY
    private var gemma = EngineAvailability.DOWNLOADING
    private var foreground = true
    private val engines =
        object : OnDeviceEngineStates {
            override val isForeground: Boolean get() = foreground

            override suspend fun nanoAvailability() = nano

            override suspend fun gemmaAvailability() = gemma
        }
    private val network =
        object : NetworkStateSource {
            override val state = MutableStateFlow(NetworkState(online = true, metered = true))
        }
    private val provider = BridgeDeviceStateProvider(engines, network)

    @Test
    fun `it reports the engines, the foreground and the network`() =
        runTest {
            assertThat(provider.current())
                .isEqualTo(
                    DeviceState(
                        nano = EngineAvailability.READY,
                        gemma = EngineAvailability.DOWNLOADING,
                        foreground = true,
                        online = true,
                        metered = true,
                    ),
                )
        }

    @Test
    fun `each read is current`() =
        runTest {
            provider.current()
            nano = EngineAvailability.EXHAUSTED
            gemma = EngineAvailability.READY
            foreground = false
            network.state.value = NetworkState.OFFLINE

            assertThat(provider.current())
                .isEqualTo(
                    DeviceState(
                        nano = EngineAvailability.EXHAUSTED,
                        gemma = EngineAvailability.READY,
                        foreground = false,
                        online = false,
                        metered = false,
                    ),
                )
        }
}
