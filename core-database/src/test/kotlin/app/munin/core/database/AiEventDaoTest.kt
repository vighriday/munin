package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AiFlightTotal
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class AiEventDaoTest {
    private lateinit var db: MuninDatabase

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MuninDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun event(
        at: Long = 1L,
        leftDevice: Boolean = true,
        origin: String? = "CREATOR_TEXT",
        bytes: Long = 0,
    ) = AiEventEntity(
        occurredAt = at,
        kind = "AI_CALL",
        outcome = "SERVED",
        task = "CARD_EXTRACT",
        route = "PREFER_ON_DEVICE",
        engine = if (leftDevice) "CLOUD" else "NANO",
        modelId = "model",
        inferenceMode = "PREFER_ON_DEVICE",
        reasonCodes = "ON_DEVICE_PREFERRED",
        latencyMs = 10,
        estimatedTokens = 20,
        dataOrigin = origin,
        leftDevice = leftDevice,
        destination = if (leftDevice) "example.test" else null,
        payload = if (leftDevice) "caption" else null,
        payloadBytes = bytes,
        payloadSha256 = if (leftDevice) "digest" else null,
        memoryObjectId = null,
    )

    @Test
    fun `insert returns increasing sequence numbers`() =
        runBlocking<Unit> {
            val first = db.aiEventDao().insert(event())
            val second = db.aiEventDao().insert(event())

            assertThat(second).isGreaterThan(first)
        }

    @Test
    fun `flights list only what left the phone, newest first`() =
        runBlocking<Unit> {
            val dao = db.aiEventDao()
            dao.insert(event(at = 1, bytes = 10))
            dao.insert(event(at = 2, leftDevice = false))
            dao.insert(event(at = 3, bytes = 30))

            val flights = dao.observeFlights(limit = 10).first()

            assertThat(flights.map { it.occurredAt }).containsExactly(3L, 1L).inOrder()
        }

    @Test
    fun `flights honor the limit`() =
        runBlocking<Unit> {
            val dao = db.aiEventDao()
            repeat(3) { dao.insert(event(at = it.toLong())) }

            assertThat(dao.observeFlights(limit = 2).first()).hasSize(2)
        }

    @Test
    fun `totals count requests and bytes per kind of data since a time`() =
        runBlocking<Unit> {
            val dao = db.aiEventDao()
            dao.insert(event(at = 5, bytes = 999)) // before the window
            dao.insert(event(at = 10, bytes = 100))
            dao.insert(event(at = 20, bytes = 200))
            dao.insert(event(at = 20, origin = "USER_AGGREGATE", bytes = 7))
            dao.insert(event(at = 20, origin = null)) // a model download: no personal data
            dao.insert(event(at = 20, leftDevice = false, bytes = 500)) // stayed on the phone

            val totals = dao.observeFlightTotals(sinceMs = 10).first()

            assertThat(totals).containsExactly(
                AiFlightTotal("CREATOR_TEXT", calls = 2, bytes = 300),
                AiFlightTotal("USER_AGGREGATE", calls = 1, bytes = 7),
                AiFlightTotal(null, calls = 1, bytes = 0),
            )
        }

    @Test
    fun `purging removes old on-device rows and never a flight`() =
        runBlocking<Unit> {
            val dao = db.aiEventDao()
            dao.insert(event(at = 1, leftDevice = false))
            dao.insert(event(at = 1, leftDevice = true))
            dao.insert(event(at = 100, leftDevice = false))

            val removed = dao.purgeOnDeviceBefore(cutoffMs = 50)

            assertThat(removed).isEqualTo(1)
            assertThat(dao.observeFlights(limit = 10).first()).hasSize(1)
            assertThat(dao.observeFlightTotals(sinceMs = 0).first().single().calls).isEqualTo(1)
        }
}
