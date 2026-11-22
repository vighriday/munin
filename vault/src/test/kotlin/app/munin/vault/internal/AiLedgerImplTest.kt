package app.munin.vault.internal

import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AiFlightTotal
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import app.munin.core.routing.SentPayload
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class AiLedgerImplTest {
    private class FakeDao(
        private val failure: Exception? = null,
    ) : AiEventDao {
        val rows = mutableListOf<AiEventEntity>()

        override suspend fun insert(event: AiEventEntity): Long {
            failure?.let { throw it }
            rows += event
            return rows.size.toLong()
        }

        override fun observeFlights(limit: Int): Flow<List<AiEventEntity>> = flowOf(rows)

        override fun observeFlightTotals(sinceMs: Long): Flow<List<AiFlightTotal>> = flowOf(emptyList())

        override suspend fun purgeOnDeviceBefore(cutoffMs: Long) = 0
    }

    private object Clock : MuninClock {
        override fun now(): Instant = Instant.ofEpochMilli(1_234)
    }

    private object Silent : MuninLogger {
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

    @Test
    fun `a cloud call stores everything the ledger promises`() =
        runTest {
            val dao = FakeDao()
            val payload = SentPayload("creator caption")

            val id =
                AiLedgerImpl(dao, Clock, Silent).record(
                    LedgerEntry(
                        kind = LedgerEventKind.AI_CALL,
                        destination = "firebasevertexai.googleapis.com",
                        outcome = LedgerOutcome.SERVED,
                        task = AiTask.TRANSLATE,
                        route = Route.PREFER_IN_CLOUD,
                        engine = AiEngine.CLOUD,
                        modelId = "gemini-test",
                        inferenceMode = "PREFER_IN_CLOUD",
                        reasons = listOf(ReasonCode.CLOUD_TRANSLATION, ReasonCode.SCREENED_ON_DEVICE),
                        latencyMs = 420,
                        estimatedTokens = 33,
                        origin = DataOrigin.CREATOR_TEXT,
                        sent = payload,
                        memoryId = "memory-1",
                    ),
                )

            assertThat(id).isEqualTo(1L)
            assertThat(dao.rows.single())
                .isEqualTo(
                    AiEventEntity(
                        seq = 0,
                        occurredAt = 1_234,
                        kind = "AI_CALL",
                        outcome = "SERVED",
                        task = "TRANSLATE",
                        route = "PREFER_IN_CLOUD",
                        engine = "CLOUD",
                        modelId = "gemini-test",
                        inferenceMode = "PREFER_IN_CLOUD",
                        reasonCodes = "CLOUD_TRANSLATION,SCREENED_ON_DEVICE",
                        latencyMs = 420,
                        estimatedTokens = 33,
                        dataOrigin = "CREATOR_TEXT",
                        leftDevice = true,
                        destination = "firebasevertexai.googleapis.com",
                        payload = "creator caption",
                        payloadBytes = payload.byteCount,
                        payloadSha256 = payload.sha256,
                        memoryObjectId = "memory-1",
                    ),
                )
        }

    @Test
    fun `a model download stores no payload`() =
        runTest {
            val dao = FakeDao()

            AiLedgerImpl(dao, Clock, Silent).record(LedgerEntry.modelDownload("gemma", "huggingface.co"))

            val row = dao.rows.single()
            assertThat(row.leftDevice).isTrue()
            assertThat(row.payload).isNull()
            assertThat(row.payloadBytes).isEqualTo(0)
            assertThat(row.outcome).isEqualTo("REQUESTED")
        }

    @Test
    fun `a failed write reports no row instead of throwing`() =
        runTest {
            val ledger = AiLedgerImpl(FakeDao(IllegalStateException("vault locked")), Clock, Silent)

            assertThat(ledger.record(LedgerEntry.configFetch("example.test"))).isNull()
        }

    @Test(expected = CancellationException::class)
    fun `cancellation is not mistaken for a failed write`() =
        runTest {
            AiLedgerImpl(FakeDao(CancellationException("stop")), Clock, Silent)
                .record(LedgerEntry.configFetch("example.test"))
            Unit
        }
}
