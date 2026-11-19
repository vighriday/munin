package app.munin.core.ai.firebase

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.net.NetworkState
import app.munin.core.ai.net.NetworkStateSource
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Remote Config is contacted only outside Sealed mode, in a configured build, while online. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RemoteSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsDataStore(
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tmp.root, "settings.preferences_pb") },
            ),
        )
    }
    private val network =
        object : NetworkStateSource {
            override val state = MutableStateFlow(ONLINE)
        }

    /** What the fake Remote Config serves; a null value makes the fetch throw. */
    @Volatile private var served: AiRemoteValues? = AiRemoteValues.DEFAULTS.copy(cloudModel = "gemini-test-model")

    /** Counted from whichever thread fetches, read from the test thread. */
    private val fetchCount = AtomicInteger()
    private val fetches: Int
        get() = fetchCount.get()
    private val source =
        RemoteConfigSource {
            fetchCount.incrementAndGet()
            served ?: error("Remote Config unavailable")
        }

    private fun remoteSettings(config: FirebaseProjectConfig = FirebaseBootstrapTest.CONFIGURED) =
        RemoteSettings(
            bootstrap = FirebaseBootstrap(context, config, AppCheckMode.DEBUG) { _, _ -> },
            settings = settings,
            network = network,
            source = source,
            logger = SilentLogger,
        )

    @After
    fun tearDown() {
        scope.cancel()
        FirebaseApp.clearInstancesForTest()
    }

    @Test
    fun `the compiled-in defaults hold until a fetch succeeds`() {
        assertThat(remoteSettings().values.value).isEqualTo(AiRemoteValues.DEFAULTS)
    }

    @Test
    fun `Sealed mode never contacts Remote Config`() =
        runBlocking {
            val remote = remoteSettings()

            assertThat(remote.fetchIfAllowed()).isEqualTo(FetchOutcome.SKIPPED_SEALED)
            assertThat(fetches).isEqualTo(0)
            assertThat(FirebaseApp.getApps(context)).isEmpty()
        }

    @Test
    fun `a build without a project never contacts Remote Config`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)

            assertThat(remoteSettings(FirebaseBootstrapTest.UNCONFIGURED).fetchIfAllowed())
                .isEqualTo(FetchOutcome.NOT_CONFIGURED)
            assertThat(fetches).isEqualTo(0)
        }

    @Test
    fun `offline never contacts Remote Config`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)
            network.state.value = NetworkState.OFFLINE

            assertThat(remoteSettings().fetchIfAllowed()).isEqualTo(FetchOutcome.OFFLINE)
            assertThat(fetches).isEqualTo(0)
        }

    @Test
    fun `an allowed fetch publishes the served values, with malformed ones replaced by defaults`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)
            served = AiRemoteValues.DEFAULTS.copy(cloudModel = " ", chatModel = "gemini-chat-test", dailyBudget = -5)
            val remote = remoteSettings()

            assertThat(remote.fetchIfAllowed()).isEqualTo(FetchOutcome.FETCHED)
            assertThat(remote.values.value)
                .isEqualTo(AiRemoteValues.DEFAULTS.copy(chatModel = "gemini-chat-test"))
        }

    @Test
    fun `a failed fetch keeps the values already in force`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BOOST)
            val remote = remoteSettings()
            remote.fetchIfAllowed()
            served = null

            assertThat(remote.fetchIfAllowed()).isEqualTo(FetchOutcome.FAILED)
            assertThat(remote.values.value.cloudModel).isEqualTo("gemini-test-model")
        }

    @Test
    fun `following the privacy mode fetches once the user leaves Sealed mode`() =
        runBlocking {
            val remote = remoteSettings()
            val job = scope.launch { remote.followPrivacyMode() }
            delay(SETTLE_MS)
            assertThat(fetches).isEqualTo(0)

            settings.setPrivacyMode(PrivacyMode.BALANCED)
            withTimeout(WAIT_MS) { while (fetches == 0) delay(POLL_MS) }

            assertThat(remote.values.value.cloudModel).isEqualTo("gemini-test-model")
            job.cancel()
        }

    @Test
    fun `choosing Sealed shuts the cloud app down`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BOOST)
            val remote = remoteSettings()
            val job = scope.launch { remote.followPrivacyMode() }
            withTimeout(WAIT_MS) { while (fetches == 0) delay(POLL_MS) }
            assertThat(FirebaseApp.getApps(context)).isNotEmpty()

            settings.setPrivacyMode(PrivacyMode.SEALED)
            withTimeout(WAIT_MS) { while (FirebaseApp.getApps(context).isNotEmpty()) delay(POLL_MS) }

            assertThat(remote.fetchIfAllowed()).isEqualTo(FetchOutcome.SKIPPED_SEALED)
            assertThat(FirebaseApp.getApps(context)).isEmpty()
            job.cancel()
        }

    private object SilentLogger : MuninLogger {
        override fun d(
            tag: String,
            message: String,
        ) = Unit

        override fun i(
            tag: String,
            message: String,
        ) = Unit

        override fun w(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) = Unit

        override fun e(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) = Unit
    }

    private companion object {
        val ONLINE = NetworkState(online = true, metered = false)
        const val SETTLE_MS = 300L
        const val WAIT_MS = 5_000L
        const val POLL_MS = 20L
    }
}
