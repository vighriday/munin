package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class SpanIngestorTest {
    private class FakeWatchSpanRepo : WatchSpanRepository {
        val saved = mutableListOf<WatchSpan>()

        override suspend fun save(span: WatchSpan): AppResult<Unit> {
            saved += span
            return AppResult.Success(Unit)
        }

        override suspend fun getById(id: WatchSpanId): WatchSpan? = saved.firstOrNull { it.id == id }

        override suspend fun forSession(sessionId: SessionId): List<WatchSpan> =
            saved.filter { it.sessionId == sessionId }

        override fun observeRecent(limit: Int): Flow<List<WatchSpan>> = flowOf(saved.takeLast(limit))

        override suspend fun recentSnapshot(limit: Int): List<WatchSpan> = saved.takeLast(limit)

        override suspend fun between(
            fromMs: Long,
            toMs: Long,
            limit: Int,
        ): List<WatchSpan> = saved.filter { it.enterAt.toEpochMilli() in fromMs until toMs }.take(limit)

        override suspend fun topByAttention(limit: Int): List<String> = emptyList()

        override suspend fun linkToMemory(
            spanId: WatchSpanId,
            memoryId: String,
        ): AppResult<Unit> = AppResult.Success(Unit)
    }

    private class FakeSessions : SessionRepository {
        val bumps = mutableListOf<String>()

        override suspend fun start(session: CaptureSession): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun end(
            id: app.munin.core.model.SessionId,
            endedAtMs: Long,
        ): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun incrementReelCount(id: app.munin.core.model.SessionId): AppResult<Unit> {
            bumps += id.value
            return AppResult.Success(Unit)
        }

        override suspend fun closeStale(keepOpen: app.munin.core.model.SessionId?): AppResult<Int> =
            AppResult.Success(
                0,
            )

        override fun observeRecent(limit: Int): Flow<List<CaptureSession>> = flowOf(emptyList())

        override suspend fun count(): Long = 0
    }

    private class FakeQueue : IngestionQueue {
        val enqueued = mutableListOf<IngestionJob>()

        override suspend fun enqueue(job: IngestionJob): AppResult<EnqueueOutcome> {
            val dup = enqueued.any { it.idempotencyKey == job.idempotencyKey }
            if (!dup) enqueued += job
            return AppResult.Success(if (dup) EnqueueOutcome.DEDUPED else EnqueueOutcome.ENQUEUED)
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
        ): AppResult<Boolean> = AppResult.Success(false)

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

        override fun observeRecent(limit: Int): Flow<List<IngestionJob>> = flowOf(enqueued)

        override suspend fun pendingCount(): Long = enqueued.size.toLong()
    }

    private fun span(id: String) =
        WatchSpan(
            id = WatchSpanId("0198000$id-0000-7000-8000-000000000000"),
            sessionId = SessionId.new(),
            sourceApp = SourceApp.TIKTOK,
            enterAt = Instant.EPOCH,
            exitAt = Instant.ofEpochMilli(3_000),
            dwellMs = 3_000,
            loopCount = 0,
            wasReplayed = false,
            interacted = false,
            interactions = emptySet(),
            exitVelocity = 900f,
            contentHash = "h",
            attention =
                AttentionSignals(
                    dwellBucket = DwellBucket.BRIEF,
                    wasReplayed = false,
                    interacted = false,
                    deviceStillness = 0.5f,
                    exitVelocity = 900f,
                    score = 0.3f,
                ),
        )

    @Test
    fun `ingest persists the span and enqueues one enrichment job`() =
        runTest {
            val repo = FakeWatchSpanRepo()
            val queue = FakeQueue()
            val sessions = FakeSessions()
            SpanIngestor(repo, queue, sessions).ingest(span("1"))
            assertThat(repo.saved).hasSize(1)
            assertThat(queue.enqueued).hasSize(1)
            assertThat(queue.enqueued.first().watchSpanId).isEqualTo(repo.saved.first().id.value)
            assertThat(sessions.bumps).hasSize(1)
        }

    @Test
    fun `re-ingesting the same span does not double-enqueue`() =
        runTest {
            val repo = FakeWatchSpanRepo()
            val queue = FakeQueue()
            val ingestor = SpanIngestor(repo, queue, FakeSessions())
            val s = span("1")
            ingestor.ingest(s)
            ingestor.ingest(s)
            // Upsert saved twice, but the queue deduped on the span-derived key.
            assertThat(queue.enqueued).hasSize(1)
        }

    @Test
    fun `an excluded reel is saved with no content and no job`() =
        runTest {
            val repo = FakeWatchSpanRepo()
            val queue = FakeQueue()
            val sessions = FakeSessions()
            val excluded = span("2").copy(creatorHandle = "someone", captionText = "a caption")

            SpanIngestor(repo, queue, sessions).ingestWithoutContent(excluded)

            val saved = repo.saved.single()
            assertThat(saved.id).isEqualTo(excluded.id)
            assertThat(saved.creatorHandle).isNull()
            assertThat(saved.captionText).isNull()
            assertThat(saved.contentHash).isNull()
            assertThat(queue.enqueued).isEmpty()
            assertThat(sessions.bumps).hasSize(1)
        }
}
