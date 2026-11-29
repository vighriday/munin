package app.munin.extractor.catchup

import app.munin.core.ai.ondevice.GemmaState
import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.core.model.WatchSpanId
import app.munin.core.routing.PrivacyMode
import app.munin.vault.EnqueueOutcome
import app.munin.vault.IngestionJob
import app.munin.vault.IngestionQueue
import app.munin.vault.ModelRereads
import app.munin.vault.RulesOnlyMemory
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/** Memories only the rules have read are queued again, once each, when a model may read them. */
class ModelRereadSchedulerTest {
    private class Rereads(
        private val memories: List<RulesOnlyMemory>,
    ) : ModelRereads {
        override suspend fun rulesOnly(): List<RulesOnlyMemory> = memories
    }

    private class Queue : IngestionQueue {
        val jobs = mutableListOf<IngestionJob>()

        override suspend fun enqueue(job: IngestionJob): AppResult<EnqueueOutcome> {
            jobs += job
            return AppResult.Success(EnqueueOutcome.ENQUEUED)
        }

        override suspend fun claim(
            now: Long,
            max: Int,
        ): List<IngestionJob> = emptyList()

        override suspend fun complete(jobId: String): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun fail(
            jobId: String,
            error: String,
            now: Long,
        ): AppResult<Boolean> = AppResult.Success(true)

        override suspend fun defer(
            jobId: String,
            now: Long,
            until: Long,
        ): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun claimForCatchUp(
            now: Long,
            max: Int,
        ): List<IngestionJob> = emptyList()

        override suspend fun catchUpCount(now: Long): Long = 0

        override fun observeRecent(limit: Int): Flow<List<IngestionJob>> = emptyFlow()

        override suspend fun pendingCount(): Long = jobs.size.toLong()
    }

    private class Clock(
        var at: Instant,
    ) : MuninClock {
        override fun now(): Instant = at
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

    private val memories =
        listOf(
            RulesOnlyMemory(MemoryId("mem-1"), WatchSpanId("span-1")),
            RulesOnlyMemory(MemoryId("mem-2"), WatchSpanId("span-2")),
        )

    @Test
    fun `each rules-only memory is queued for Tier 2 from its span`() =
        runTest {
            val queue = Queue()
            val scheduler = ModelRereadScheduler(Rereads(memories), queue, Clock(Instant.EPOCH), SilentLogger)

            assertThat(scheduler.queueRulesOnly()).isEqualTo(2)

            assertThat(queue.jobs.map { it.watchSpanId }).containsExactly("span-1", "span-2").inOrder()
            assertThat(queue.jobs.map { it.memoryId }).containsExactly("mem-1", "mem-2").inOrder()
        }

    @Test
    fun `a later pass queues the same memories again under new keys`() =
        runTest {
            val queue = Queue()
            val clock = Clock(Instant.EPOCH)
            val scheduler = ModelRereadScheduler(Rereads(memories), queue, clock, SilentLogger)

            scheduler.queueRulesOnly()
            clock.at = Instant.EPOCH.plusSeconds(60)
            scheduler.queueRulesOnly()

            assertThat(queue.jobs).hasSize(4)
            assertThat(queue.jobs.map { it.idempotencyKey }.toSet()).hasSize(4)
        }

    @Test
    fun `a model may read once Munin leaves Sealed or Gemma is ready`() =
        runTest {
            val mode = MutableStateFlow(PrivacyMode.SEALED)
            val gemma = MutableStateFlow<GemmaState>(GemmaState.NotForThisPhone)
            val seen = mutableListOf<Boolean>()
            val readable = modelMayRead(mode, gemma)

            seen += readable.take(1).toList()
            mode.value = PrivacyMode.BALANCED
            seen += readable.take(1).toList()
            mode.value = PrivacyMode.SEALED
            gemma.value = GemmaState.Ready
            seen += readable.take(1).toList()
            gemma.value = GemmaState.NotForThisPhone
            seen += readable.take(1).toList()

            assertThat(seen).containsExactly(false, true, true, false).inOrder()
        }
}
