package app.munin.capture

import app.munin.core.common.DispatcherProvider
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Test

class SettingsCaptureAppPolicyTest {
    private val disabled = MutableSharedFlow<Set<String>>(replay = 1)
    private val settings = mockk<SettingsDataStore> { every { disabledSourceApps } returns disabled }
    private val dispatchers =
        object : DispatcherProvider {
            override val io: CoroutineDispatcher = Dispatchers.Unconfined
            override val default: CoroutineDispatcher = Dispatchers.Unconfined
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }

    private fun policy() = SettingsCaptureAppPolicy(settings, dispatchers)

    @Test
    fun `no app is read until the setting has loaded`() {
        val policy = policy()

        assertThat(policy.isEnabled(SourceApp.INSTAGRAM_REELS)).isFalse()
        assertThat(policy.isEnabled(SourceApp.YOUTUBE_SHORTS)).isFalse()
    }

    @Test
    fun `once loaded only the app the user switched off is refused`() {
        val policy = policy()

        disabled.tryEmit(setOf(SourceApp.INSTAGRAM_REELS.name))

        assertThat(policy.isEnabled(SourceApp.INSTAGRAM_REELS)).isFalse()
        assertThat(policy.isEnabled(SourceApp.YOUTUBE_SHORTS)).isTrue()
    }

    @Test
    fun `an empty setting leaves every app on`() {
        val policy = policy()

        disabled.tryEmit(emptySet())

        assertThat(policy.isEnabled(SourceApp.INSTAGRAM_REELS)).isTrue()
        assertThat(policy.isEnabled(SourceApp.YOUTUBE_SHORTS)).isTrue()
    }
}
