package app.munin.extractor.catchup

import app.munin.core.ai.inference.DeviceStateProvider
import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.routing.DeviceState
import app.munin.core.routing.EngineAvailability
import app.munin.extractor.tier2.Tier2Upgrader
import app.munin.vault.CatchUpProgress
import app.munin.vault.EnqueueOutcome
import app.munin.vault.IngestionJob
import app.munin.vault.IngestionQueue
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class CatchUpQueueTest {
    private val queue = FakeQueue()
    private val progress = mutableListOf<CatchUpProgress>()

    @Test
    fun `reads every waiting reel, shows progress on this phone, and ends idle`() =
        runTest {
            queue.add("a", "b", "c")
            val catchUp = catchUp { Tier2Upgrader.Outcome.UPGRADED }

            catchUp.drain { true }

            assertThat(queue.completed).containsExactly("a", "b", "c")
            assertThat(progress.first().remaining).isEqualTo(3)
            assertThat(progress.first().onThisPhone).isTrue()
            assertThat(catchUp.progress.value).isEqualTo(CatchUpProgress())
        }

    @Test
    fun `a reel that must keep waiting stops the catch-up and the rest go back unread`() =
        runTest {
            queue.add("a", "b")
            val catchUp = catchUp { Tier2Upgrader.Outcome.WAITING_FOR_CHARGING }

            catchUp.drain { true }

            assertThat(queue.completed).isEmpty()
            assertThat(queue.deferred.keys).containsExactly("a", "b")
            assertThat(queue.running).isEmpty()
        }

    @Test
    fun `a locked vault is never touched`() =
        runTest {
            queue.add("a")

            catchUp { Tier2Upgrader.Outcome.UPGRADED }.drain { false }

            assertThat(queue.claims).isEqualTo(0)
            assertThat(queue.completed).isEmpty()
        }

    @Test
    fun `leaving the foreground puts the reel being read back`() {
        queue.add("a", "b")
        val catchUp = catchUp { throw CancellationException("left the foreground") }

        assertThrows(CancellationException::class.java) { runBlocking { catchUp.drain { true } } }

        assertThat(queue.running).isEmpty()
        assertThat(queue.deferred.keys).containsExactly("a", "b")
        assertThat(queue.completed).isEmpty()
    }

    private fun catchUp(step: CatchUpStep): CatchUpQueue {
        val catchUp = CatchUpQueue(queue, step, Device, Clock, SilentLogger)
        queue.onClaim = { progress += catchUp.progress.value }
        return catchUp
    }

    private class FakeQueue : IngestionQueue {
        private val pending = mutableListOf<String>()
        val running = mutableSetOf<String>()
        val completed = mutableListOf<String>()
        val deferred = mutableMapOf<String, Long>()
        var claims = 0
        var onClaim: () -> Unit = {}

        fun add(vararg ids: String) = pending.addAll(ids)

        override suspend fun claimForCatchUp(
            now: Long,
            max: Int,
        ): List<IngestionJob> {
            claims++
            onClaim()
            val batch = pending.take(max)
            pending.removeAll(batch)
            running += batch
            return batch.map { IngestionJob(id = it, idempotencyKey = it, watchSpanId = "span-$it") }
        }

        override suspend fun catchUpCount(now: Long): Long = pending.size.toLong()

        override suspend fun complete(jobId: String): AppResult<Unit> {
            running -= jobId
            completed += jobId
            return AppResult.Success(Unit)
        }

        override suspend fun defer(
            jobId: String,
            now: Long,
            until: Long,
        ): AppResult<Unit> {
            running -= jobId
            deferred[jobId] = until
            return AppResult.Success(Unit)
        }

        override suspend fun fail(
            jobId: String,
            error: String,
            now: Long,
        ): AppResult<Boolean> {
            running -= jobId
            return AppResult.Success(true)
        }

        override suspend fun enqueue(job: IngestionJob): AppResult<EnqueueOutcome> =
            AppResult.Success(EnqueueOutcome.ENQUEUED)

        override suspend fun claim(
            now: Long,
            max: Int,
        ): List<IngestionJob> = emptyList()

        override fun observeRecent(limit: Int): Flow<List<IngestionJob>> = flowOf(emptyList())

        override suspend fun pendingCount(): Long = pending.size.toLong()
    }

    private object Device : DeviceStateProvider {
        override suspend fun current() =
            DeviceState(
                nano = EngineAvailability.READY,
                gemma = EngineAvailability.ABSENT,
                foreground = true,
                online = true,
                metered = false,
            )
    }

    private object Clock : MuninClock {
        override fun now(): Instant = Instant.parse("2026-11-24T10:00:00Z")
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
}
