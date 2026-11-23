package app.munin.core.ai.ondevice

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.download.ModelDownloads
import app.munin.core.model.DeviceCapability
import app.munin.core.model.ResolvedDeviceProfile
import app.munin.core.routing.AiLedger
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerFinish
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** A model request is listed before it is queued, and one the ledger can't list is not made. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GemmaDownloadLedgerTest {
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
    private val midTier =
        ResolvedDeviceProfile(DeviceCapability(totalRamMb = 6_000, isLowRamDevice = false, is64Bit = true))

    private val rows = mutableListOf<LedgerEntry>()
    private var ledgerWorks = true
    private val ledger =
        object : AiLedger {
            override suspend fun record(entry: LedgerEntry): Long? =
                if (ledgerWorks) {
                    rows += entry
                    rows.size.toLong()
                } else {
                    null
                }

            override suspend fun finish(
                rowId: Long,
                result: LedgerFinish,
            ): Boolean = ledgerWorks
        }

    private val manager by lazy { GemmaModelManager(context, midTier, settings, ledger) }

    private fun queued(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(GemmaModelManager.UNIQUE_WORK).get()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val needed = ModelDownloads.GEMMA_4_E2B.sizeBytes + 512L * 1024 * 1024
        assumeTrue("this disk has no room for the model", context.filesDir.usableSpace > needed)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `a download is listed before it is queued`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)

            assertThat(manager.startDownload()).isEqualTo(GemmaDownloadStart.STARTED)

            val row = rows.single()
            assertThat(row.kind).isEqualTo(LedgerEventKind.MODEL_DOWNLOAD)
            assertThat(row.destination).isEqualTo("huggingface.co")
            assertThat(row.modelId).isEqualTo(ModelCatalog.GEMMA_4_E2B.modelId)
            assertThat(row.sent).isNull()
            assertThat(queued()).hasSize(1)
        }

    @Test
    fun `a download the ledger cannot list is not queued`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)
            ledgerWorks = false

            assertThat(manager.startDownload()).isEqualTo(GemmaDownloadStart.NOT_RECORDED)

            assertThat(queued()).isEmpty()
        }

    @Test
    fun `sealed mode queues nothing and lists nothing`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.SEALED)

            assertThat(manager.startDownload()).isEqualTo(GemmaDownloadStart.BLOCKED_BY_SEALED_MODE)

            assertThat(rows).isEmpty()
            assertThat(queued()).isEmpty()
        }

    @Test
    fun `re-queuing a running download is not a second request`() =
        runBlocking {
            settings.setPrivacyMode(PrivacyMode.BALANCED)
            manager.startDownload()
            withTimeout(WAIT_MS) { manager.state.first { it is GemmaState.Downloading } }

            assertThat(manager.startDownload()).isEqualTo(GemmaDownloadStart.STARTED)

            assertThat(rows).hasSize(1)
        }

    @Test
    fun `both models are requested from their pinned host`() {
        ModelDownloads.all.forEach { assertThat(it.ledgerEntry().destination).isEqualTo("huggingface.co") }
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
