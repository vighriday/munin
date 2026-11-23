package app.munin.core.ai.inference

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.datastore.SettingsDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * Runs on a real Android API level because DataStore replaces its file differently below API 26, with a
 * call that can't overwrite a file on a Windows build machine.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CloudBudgetTest {
    @get:Rule val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val settings = FakeSettings(values = AiRemoteValues.DEFAULTS.copy(dailyBudget = 3))
    private val budget = CloudBudget(SettingsDataStore(MemoryDataStore()), settings, clock)

    @Test
    fun `reserving counts against the remote limit`() =
        runTest {
            assertThat(budget.left()).isEqualTo(3)

            budget.tryReserve()
            budget.tryReserve()

            assertThat(budget.left()).isEqualTo(1)
        }

    @Test
    fun `nothing is reserved past the limit`() =
        runTest {
            repeat(3) { assertThat(budget.tryReserve()).isNotNull() }

            assertThat(budget.tryReserve()).isNull()
            assertThat(budget.left()).isEqualTo(0)
        }

    @Test
    fun `a request that stayed on the phone is given back`() =
        runTest {
            val reservation = checkNotNull(budget.tryReserve())

            budget.release(reservation)

            assertThat(budget.left()).isEqualTo(3)
        }

    @Test
    fun `giving back can't go below zero`() =
        runTest {
            val reservation = checkNotNull(budget.tryReserve())

            budget.release(reservation)
            budget.release(reservation)

            assertThat(budget.left()).isEqualTo(3)
        }

    @Test
    fun `the count starts again on a new day`() =
        runTest {
            repeat(3) { budget.tryReserve() }
            assertThat(budget.left()).isEqualTo(0)

            clock.nowMs += Duration.ofDays(1).toMillis()

            assertThat(budget.left()).isEqualTo(3)
            assertThat(budget.tryReserve()).isNotNull()
            assertThat(budget.left()).isEqualTo(2)
        }

    @Test
    fun `yesterday's request given back today doesn't touch today's count`() =
        runTest {
            val yesterday = checkNotNull(budget.tryReserve())
            clock.nowMs += Duration.ofDays(1).toMillis()
            budget.tryReserve()

            budget.release(yesterday)

            assertThat(budget.left()).isEqualTo(2)
        }

    @Test
    fun `a lower remote limit applies at once`() =
        runTest {
            repeat(2) { budget.tryReserve() }

            settings.values = settings.values.copy(dailyBudget = 1)

            assertThat(budget.left()).isEqualTo(0)
            assertThat(budget.tryReserve()).isNull()
        }

    @Test
    fun `a limit of zero allows nothing`() =
        runTest {
            settings.values = settings.values.copy(dailyBudget = 0)

            assertThat(budget.left()).isEqualTo(0)
            assertThat(budget.tryReserve()).isNull()
        }

    @Test
    fun `concurrent requests can't overrun the budget`() {
        val file = File(tmp.root, "concurrent.preferences_pb")
        runBlocking {
            val job = Job()
            val shared = budgetOn(file, job)

            val results =
                coroutineScope {
                    List(20) { async(Dispatchers.Default) { shared.tryReserve() } }.awaitAll()
                }

            assertThat(results.count { it != null }).isEqualTo(3)
            assertThat(shared.left()).isEqualTo(0)
            job.cancelAndJoin()
        }
    }

    @Test
    fun `the count survives the process dying`() {
        val file = File(tmp.root, "restart.preferences_pb")
        runBlocking {
            val first = Job()
            val before = budgetOn(file, first)
            assertThat(before.tryReserve()).isNotNull()
            assertThat(before.tryReserve()).isNotNull()
            first.cancelAndJoin()

            val second = Job()
            val after = budgetOn(file, second)

            assertThat(after.left()).isEqualTo(1)
            assertThat(after.tryReserve()).isNotNull()
            assertThat(after.tryReserve()).isNull()
            second.cancelAndJoin()
        }
    }

    /** A budget over the real on-disk store, as the app has it. */
    private fun budgetOn(
        file: File,
        job: Job,
    ): CloudBudget {
        val store =
            PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + job),
                produceFile = { file },
            )
        return CloudBudget(SettingsDataStore(store), settings, clock)
    }
}
