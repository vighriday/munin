package app.munin.extractor.sample

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.recorder.service.SpanOutcome
import app.munin.recorder.service.SpanPipeline
import app.munin.segmenter.AttentionScorer
import app.munin.vault.CaptureSession
import app.munin.vault.MemoryRepository
import app.munin.vault.RetentionEngine
import app.munin.vault.SessionRepository
import app.munin.vault.SourceAppContents
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * The sample reels go through the capture spine's own pipeline, once each: loading twice adds nothing,
 * a partial vault gets only what it lacks, and removal is the retention cascade.
 */
class SampleReelLoaderTest {
    private val json = File(System.getProperty("munin.sharedDir"), "sample-memory.json").readText()
    private val file = SampleMemoryFile.parse(json)
    private val now = Instant.parse("2026-11-27T12:00:00Z")
    private val sittings = SampleSittings(AttentionScorer(), ZoneOffset.UTC)

    /** The vault's sample spans: what the pipeline stored. */
    private val stored = linkedMapOf<WatchSpanId, WatchSpan>()
    private val startedSessions = mutableListOf<CaptureSession>()
    private var outcome = SpanOutcome.STORED
    private var wakes = 0

    private val contents =
        object : SourceAppContents {
            override fun observeMemoryCount(app: SourceApp): Flow<Int> = flowOf(stored.size)

            override suspend fun watchSpanIds(app: SourceApp): Set<WatchSpanId> =
                stored.values.filter { it.sourceApp == app }.mapTo(mutableSetOf()) { it.id }
        }
    private val pipeline =
        mockk<SpanPipeline>().also { pipeline ->
            coEvery { pipeline.process(any()) } answers {
                val span = firstArg<WatchSpan>()
                if (outcome == SpanOutcome.STORED) stored[span.id] = span
                outcome
            }
        }
    private val sessions =
        mockk<SessionRepository>().also { sessions ->
            coEvery { sessions.start(any()) } answers {
                startedSessions += firstArg<CaptureSession>()
                AppResult.Success(Unit)
            }
        }
    private val retention = mockk<RetentionEngine>()
    private val memories = mockk<MemoryRepository>()

    private val loader =
        SampleReelLoader(
            source =
                object : SampleMemorySource {
                    override val packageName = "app.munin"

                    override fun read(): String = json
                },
            contents = contents,
            memories = memories,
            sessions = sessions,
            pipeline = pipeline,
            retention = retention,
            onLoaded = { wakes++ },
            sittings = sittings,
            clock =
                object : MuninClock {
                    override fun now(): Instant = now
                },
            logger = mockk<MuninLogger>(relaxed = true),
        )

    @Test
    fun `every sample reel goes through the capture pipeline as a sample span`() =
        runTest {
            val result = loader.load()

            assertThat((result as AppResult.Success).data).isEqualTo(file.reels.size)
            assertThat(stored.keys.map { it.value }).containsExactlyElementsIn(file.reels.map { it.id })
            assertThat(stored.values.map { it.sourceApp }.toSet()).containsExactly(SourceApp.SAMPLE)
            assertThat(startedSessions.map { it.sourceApp }.toSet()).containsExactly(SourceApp.SAMPLE)
            // The foreground catch-up is woken once, to read the new jobs through hybrid inference.
            assertThat(wakes).isEqualTo(1)
        }

    @Test
    fun `loading twice adds nothing`() =
        runTest {
            loader.load()
            val second = loader.load()

            assertThat((second as AppResult.Success).data).isEqualTo(0)
            coVerify(exactly = file.reels.size) { pipeline.process(any()) }
            assertThat(wakes).isEqualTo(1)
        }

    @Test
    fun `a vault that lost some samples gets back only those`() =
        runTest {
            loader.load()
            stored.remove(WatchSpanId("sample-01"))
            stored.remove(WatchSpanId("sample-20"))

            val again = loader.load()

            assertThat((again as AppResult.Success).data).isEqualTo(2)
            coVerify(exactly = file.reels.size + 2) { pipeline.process(any()) }
            assertThat(stored).hasSize(file.reels.size)
        }

    @Test
    fun `a span the vault could not save fails the load, and a retry adds it`() =
        runTest {
            outcome = SpanOutcome.DROPPED_VAULT_UNAVAILABLE
            assertThat(loader.load()).isInstanceOf(AppResult.Failure::class.java)
            assertThat(wakes).isEqualTo(0)

            outcome = SpanOutcome.STORED
            assertThat((loader.load() as AppResult.Success).data).isEqualTo(file.reels.size)
        }

    @Test
    fun `removing deletes every sample through the retention cascade`() =
        runTest {
            coEvery { retention.deleteFrom(SourceApp.SAMPLE) } returns AppResult.Success(file.reels.size)

            assertThat((loader.remove() as AppResult.Success).data).isEqualTo(file.reels.size)
            coVerify(exactly = 1) { retention.deleteFrom(SourceApp.SAMPLE) }
        }

    @Test
    fun `only a memory from the sample source is a sample`() =
        runTest {
            coEvery { memories.getById(MemoryId("mem-fp-sample-01")) } returns memory(SourceApp.SAMPLE)
            coEvery { memories.getById(MemoryId("mem-captured")) } returns memory(SourceApp.INSTAGRAM_REELS)
            coEvery { memories.getById(MemoryId("mem-gone")) } returns null

            assertThat(loader.isSample(MemoryId("mem-fp-sample-01"))).isTrue()
            assertThat(loader.isSample(MemoryId("mem-captured"))).isFalse()
            assertThat(loader.isSample(MemoryId("mem-gone"))).isFalse()
        }

    // --- The spans themselves ---

    @Test
    fun `the samples cover this week and the week before, one session per day`() {
        val built = sittings.build(file, now, "app.munin")
        val spans = built.flatMap { it.spans }
        val ages = spans.map { Duration.between(it.enterAt, now) }

        assertThat(spans).hasSize(file.reels.size)
        assertThat(ages.all { it > Duration.ZERO && it < Duration.ofDays(14) }).isTrue()
        // Most fall in the last seven days, and enough in the seven before for What Changed to compare.
        assertThat(ages.count { it < Duration.ofDays(7) }).isGreaterThan(file.reels.size / 2)
        assertThat(ages.count { it >= Duration.ofDays(7) }).isAtLeast(5)
        built.forEach { sitting ->
            val days = sitting.spans.map { it.enterAt.atZone(ZoneOffset.UTC).toLocalDate() }.toSet()
            assertThat(days).hasSize(1)
            assertThat(sitting.spans.all { it.sessionId == sitting.session.id }).isTrue()
            assertThat(sitting.session.startedAtMs).isEqualTo(sitting.spans.first().enterAt.toEpochMilli())
            assertThat(sitting.session.endedAtMs).isEqualTo(sitting.spans.last().exitAt.toEpochMilli())
        }
        assertThat(built.map { it.session.id }.toSet()).hasSize(built.size)
    }

    @Test
    fun `a sample span carries what a captured reel would, under a stable id`() {
        val first = sittings.build(file, now, "app.munin").flatMap { it.spans }
        val later = sittings.build(file, now.plusSeconds(3_600), "app.munin").flatMap { it.spans }
        val dal = first.single { it.id == WatchSpanId("sample-01") }
        val reel = file.reels.single { it.id == "sample-01" }

        assertThat(later.map { it.id }).containsExactlyElementsIn(first.map { it.id })
        assertThat(dal.contentHash).isEqualTo("sample-01")
        assertThat(dal.creatorHandle).isEqualTo(reel.creator)
        assertThat(dal.captionText).startsWith(reel.caption)
        // Hashtags close the caption, as on the reel's page: the extractor takes its topic from them.
        assertThat(dal.captionText).endsWith(reel.hashtags.joinToString(" "))
        assertThat(dal.dwellMs).isEqualTo((reel.dwellSeconds * 1_000).toLong())
        assertThat(dal.wasReplayed).isEqualTo(reel.rewatched)
        assertThat(dal.interacted).isEqualTo(reel.saved)
        assertThat(dal.attention.score).isGreaterThan(0f)
    }

    private fun memory(app: SourceApp) =
        MemoryObject(
            id = MemoryId("mem"),
            sourceApp = app,
            capturedAt = now,
            sessionId = SessionId("s"),
        )
}
