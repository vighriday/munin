package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.vault.fakes.FakeIngestionJobDao
import app.munin.vault.internal.IngestionQueueImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class IngestionQueueTest {
    private var nowMs = 1_000_000L
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.ofEpochMilli(nowMs)
        }
    private val dao = FakeIngestionJobDao()
    private val queue = IngestionQueueImpl(dao, clock)

    private fun job(
        id: String,
        key: String = id,
    ) = IngestionJob(id = id, idempotencyKey = key, watchSpanId = "span-$id")

    @Test
    fun `first enqueue succeeds, duplicate key is deduped`() =
        runTest {
            assertThat((queue.enqueue(job("j1")) as AppResult.Success).data).isEqualTo(EnqueueOutcome.ENQUEUED)
            // Same idempotency key → no second row.
            assertThat(
                (queue.enqueue(job("j2", key = "j1")) as AppResult.Success).data,
            ).isEqualTo(EnqueueOutcome.DEDUPED)
            assertThat(queue.pendingCount()).isEqualTo(1)
        }

    @Test
    fun `claim returns due jobs and marks them RUNNING`() =
        runTest {
            queue.enqueue(job("j1"))
            val claimed = queue.claim(now = nowMs, max = 10)
            assertThat(claimed).hasSize(1)
            assertThat(claimed.first().status).isEqualTo(IngestionStatus.RUNNING)
            // Now PENDING count is 0 (it's RUNNING), so a second claim returns nothing.
            assertThat(queue.claim(now = nowMs, max = 10)).isEmpty()
        }

    @Test
    fun `complete marks the job DONE`() =
        runTest {
            queue.enqueue(job("j1"))
            queue.claim(now = nowMs, max = 10)
            queue.complete("j1")
            assertThat(dao.getById("j1")!!.status).isEqualTo("DONE")
        }

    @Test
    fun `fail re-queues with a future next-attempt (backoff) and returns willRetry=true`() =
        runTest {
            queue.enqueue(job("j1"))
            queue.claim(now = nowMs, max = 10)
            val willRetry = (queue.fail("j1", error = "boom", now = nowMs) as AppResult.Success).data
            assertThat(willRetry).isTrue()
            val row = dao.getById("j1")!!
            assertThat(row.status).isEqualTo("PENDING")
            assertThat(row.attempts).isEqualTo(1)
            assertThat(row.nextAttemptAt).isGreaterThan(nowMs) // backed off into the future
            assertThat(row.lastError).isEqualTo("boom")
            // It is not claimable until the backoff elapses.
            assertThat(queue.claim(now = nowMs, max = 10)).isEmpty()
        }

    @Test
    fun `a job is dead-lettered after exceeding max attempts`() =
        runTest {
            queue.enqueue(job("j1"))
            var retry = true
            var guard = 0
            while (retry && guard < 20) {
                // Advance time past any backoff so it can be claimed + failed again.
                nowMs += 10_000_000L
                queue.claim(now = nowMs, max = 10)
                retry = (queue.fail("j1", error = "still failing", now = nowMs) as AppResult.Success).data
                guard++
            }
            assertThat(dao.getById("j1")!!.status).isEqualTo("DEAD")
            assertThat(retry).isFalse()
        }

    // ── Two concurrent drainers must not BOTH claim the same job ──

    @Test
    fun `atomic claim gives a job to exactly one of two racing drainers`() =
        runTest {
            queue.enqueue(job("j1"))
            // Both drainers select the same PENDING batch, but only the atomic claimOne winner keeps it.
            val a = queue.claim(now = nowMs, max = 10)
            val b = queue.claim(now = nowMs, max = 10)
            assertThat(a.map { it.id } + b.map { it.id }).containsExactly("j1") // claimed exactly once
        }

    // ── The reaper reclaims a job stranded RUNNING by process death ──

    @Test
    fun `a stale RUNNING job is reclaimed to PENDING and can be re-claimed`() =
        runTest {
            queue.enqueue(job("j1"))
            queue.claim(now = nowMs, max = 10) // → RUNNING
            assertThat(dao.getById("j1")!!.status).isEqualTo("RUNNING")

            // Simulate a process death: the RUNNING job is never completed. Advance well past the lease.
            nowMs += 20 * 60 * 1000L
            val reclaimed = queue.claim(now = nowMs, max = 10) // reaper runs inside claim, then re-claims

            assertThat(reclaimed.map { it.id }).containsExactly("j1")
            assertThat(dao.getById("j1")!!.attempts).isGreaterThan(0) // reaper bumped attempts
        }

    @Test
    fun `a fresh RUNNING job within its lease is NOT reclaimed`() =
        runTest {
            queue.enqueue(job("j1"))
            queue.claim(now = nowMs, max = 10) // → RUNNING at nowMs
            // Only a little time passes — well inside the 15-min lease.
            nowMs += 60_000L
            val reclaimed = queue.claim(now = nowMs, max = 10)
            assertThat(reclaimed).isEmpty() // still owned by the (live) first drainer
        }
}
