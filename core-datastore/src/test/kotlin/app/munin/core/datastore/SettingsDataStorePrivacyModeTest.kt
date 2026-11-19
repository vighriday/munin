package app.munin.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The privacy mode is persisted, and nothing but an explicit choice ever opens the network. */
class SettingsDataStorePrivacyModeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(tmp.root, "settings.preferences_pb") })
    }
    private val settings by lazy { SettingsDataStore(dataStore) }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `privacy mode is Sealed until the user chooses one`() =
        runTest {
            assertThat(settings.privacyMode.first()).isEqualTo(PrivacyMode.SEALED)
        }

    @Test
    fun `a chosen mode is kept`() =
        runTest {
            settings.setPrivacyMode(PrivacyMode.BALANCED)
            assertThat(settings.privacyMode.first()).isEqualTo(PrivacyMode.BALANCED)

            settings.setPrivacyMode(PrivacyMode.BOOST)
            assertThat(settings.privacyMode.first()).isEqualTo(PrivacyMode.BOOST)
        }

    @Test
    fun `an unrecognised stored value reads as Sealed`() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("privacy_mode")] = "OPEN" }
            assertThat(settings.privacyMode.first()).isEqualTo(PrivacyMode.SEALED)
        }
}
