package app.munin.core.ai.firebase

import app.munin.core.ai.net.NetworkState
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CloudStatusTest {
    private val defaults = AiRemoteValues.DEFAULTS

    @Test
    fun `a build without a project reports not configured in every mode`() {
        for (mode in PrivacyMode.entries) {
            assertThat(CloudStatus.of(configured = false, mode, defaults)).isEqualTo(CloudStatus.NotConfigured)
        }
    }

    @Test
    fun `Sealed mode reports the cloud off`() {
        assertThat(CloudStatus.of(configured = true, PrivacyMode.SEALED, defaults))
            .isEqualTo(CloudStatus.OffInSealedMode)
    }

    @Test
    fun `the remote kill switch wins over Balanced and Boost`() {
        val off = defaults.copy(cloudEnabled = false)

        assertThat(CloudStatus.of(true, PrivacyMode.BALANCED, off)).isEqualTo(CloudStatus.SwitchedOffRemotely)
        assertThat(CloudStatus.of(true, PrivacyMode.BOOST, off)).isEqualTo(CloudStatus.SwitchedOffRemotely)
    }

    @Test
    fun `Balanced in a configured build is ready with the remote model`() {
        assertThat(CloudStatus.of(true, PrivacyMode.BALANCED, defaults.copy(cloudModel = "gemini-x")))
            .isEqualTo(CloudStatus.Ready("gemini-x"))
    }
}

class NetworkStateTest {
    @Test
    fun `a validated unmetered network is online and unmetered`() {
        assertThat(NetworkState.of(hasInternet = true, validated = true, notMetered = true))
            .isEqualTo(NetworkState(online = true, metered = false))
    }

    @Test
    fun `an unvalidated network such as a captive portal is not online`() {
        assertThat(NetworkState.of(hasInternet = true, validated = false, notMetered = true).online).isFalse()
    }

    @Test
    fun `a network is metered unless it says otherwise`() {
        assertThat(NetworkState.of(hasInternet = true, validated = true, notMetered = false).metered).isTrue()
    }
}
