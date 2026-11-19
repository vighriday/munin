package app.munin.core.ai.firebase

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import com.google.firebase.FirebaseApp
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The cloud app exists only in a configured build, outside Sealed mode, once, with App Check installed. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FirebaseBootstrapTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val installs = mutableListOf<Pair<String, AppCheckMode>>()
    private val installer = AppCheckInstaller { app, mode -> installs += app.name to mode }

    private fun bootstrap(config: FirebaseProjectConfig) =
        FirebaseBootstrap(context, config, AppCheckMode.DEBUG, installer)

    @After
    fun tearDown() = FirebaseApp.clearInstancesForTest()

    @Test
    fun `a build without a project has no cloud app`() {
        val bootstrap = bootstrap(UNCONFIGURED)

        assertThat(bootstrap.cloudConfigured).isFalse()
        assertThat(bootstrap.cloudAppOrNull(PrivacyMode.BALANCED)).isNull()
        assertThat(FirebaseApp.getApps(context)).isEmpty()
    }

    @Test
    fun `Sealed mode has no cloud app even in a configured build`() {
        assertThat(bootstrap(CONFIGURED).cloudAppOrNull(PrivacyMode.SEALED)).isNull()
        assertThat(FirebaseApp.getApps(context)).isEmpty()
        assertThat(installs).isEmpty()
    }

    @Test
    fun `the cloud app is created once, for the configured project, with App Check installed`() {
        val bootstrap = bootstrap(CONFIGURED)

        val first = bootstrap.cloudAppOrNull(PrivacyMode.BALANCED)
        val second = bootstrap.cloudAppOrNull(PrivacyMode.BOOST)

        assertThat(first).isNotNull()
        assertThat(second).isSameInstanceAs(first)
        assertThat(first!!.name).isEqualTo(FirebaseApp.DEFAULT_APP_NAME)
        assertThat(first.options.projectId).isEqualTo(CONFIGURED.projectId)
        assertThat(installs).containsExactly(FirebaseApp.DEFAULT_APP_NAME to AppCheckMode.DEBUG)
    }

    @Test
    fun `releasing the cloud app deletes it, and a later allowed call builds a fresh one`() {
        val bootstrap = bootstrap(CONFIGURED)
        val first = bootstrap.cloudAppOrNull(PrivacyMode.BALANCED)

        bootstrap.releaseCloudApp()
        assertThat(FirebaseApp.getApps(context)).isEmpty()

        val second = bootstrap.cloudAppOrNull(PrivacyMode.BALANCED)
        assertThat(second).isNotNull()
        assertThat(second).isNotSameInstanceAs(first)
        assertThat(installs).hasSize(2)
    }

    @Test
    fun `releasing when no cloud app exists does nothing`() {
        bootstrap(CONFIGURED).releaseCloudApp()

        assertThat(FirebaseApp.getApps(context)).isEmpty()
        assertThat(installs).isEmpty()
    }

    @Test
    fun `a printed configuration never shows the key`() {
        assertThat(CONFIGURED.toString()).doesNotContain(CONFIGURED.apiKey)
        assertThat(CONFIGURED.toString()).contains(CONFIGURED.projectId)
    }

    companion object {
        val UNCONFIGURED = FirebaseProjectConfig(apiKey = "", appId = "", projectId = "")
        val CONFIGURED =
            FirebaseProjectConfig(
                apiKey = "test-api-key-not-real",
                appId = "1:123456789012:android:0123456789abcdef",
                projectId = "munin-test",
            )
    }
}
