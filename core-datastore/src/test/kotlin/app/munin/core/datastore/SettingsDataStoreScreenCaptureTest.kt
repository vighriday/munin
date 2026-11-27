package app.munin.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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

/** Screen capture stays blocked until the user allows it, and the choice can be taken back. */
class SettingsDataStoreScreenCaptureTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(tmp.root, "settings.preferences_pb") })
    }
    private val settings by lazy { SettingsDataStore(dataStore) }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `screen capture is blocked until the user allows it`() =
        runTest {
            assertThat(settings.screenCaptureAllowed.first()).isFalse()
        }

    @Test
    fun `allowing and then blocking screen capture is kept`() =
        runTest {
            settings.setScreenCaptureAllowed(true)
            assertThat(settings.screenCaptureAllowed.first()).isTrue()

            settings.setScreenCaptureAllowed(false)
            assertThat(settings.screenCaptureAllowed.first()).isFalse()
        }
}
