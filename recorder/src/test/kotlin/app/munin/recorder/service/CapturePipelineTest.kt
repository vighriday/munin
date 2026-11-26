package app.munin.recorder.service

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.observability.TelemetryBus
import app.munin.observability.action.ActionInventoryHolder
import app.munin.observability.model.TelemetryEvent
import app.munin.recorder.A11yEventType
import app.munin.recorder.AdapterManifest
import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import app.munin.recorder.ReelObservation
import app.munin.segmenter.ReelStateMachine
import app.munin.segmenter.Segmenter
import app.munin.vault.CaptureSession
import app.munin.vault.SessionRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/**
 * Capture scenarios run end to end through [CapturePipeline] on the JVM: real surface gates, the real
 * bridge and the real reel state machine, with only the adapter, storage and clock faked.
 */
class CapturePipelineTest {
    private var nowMs = 0L
    private val spans = mutableListOf<WatchSpan>()
    private val sessionRows = FakeSessionRepository()

    private val pipeline =
        CapturePipeline(
            registry = TestRegistry,
            segmenter = TestSegmenter(),
            spanSink = { span -> spans += span },
            sessionRepository = sessionRows,
            telemetry = NoTelemetry,
            actionInventory = ActionInventoryHolder(),
            clock =
                object : MuninClock {
                    override fun now(): Instant = Instant.ofEpochMilli(nowMs)
                },
            logger = SilentLogger,
        )

    @Test
    fun `a reel watched then swiped past is saved once with its watch time`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 4_000)
            swipe(from = "alice", to = "bob", atMs = 5_000)

            assertThat(spans.map { it.contentHash }).containsExactly(key("alice"))
            assertThat(spans.single().dwellMs).isEqualTo(5_000)
        }

    @Test
    fun `Stop closes the open reel and its session at the stop time`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 2_000)

            nowMs = 4_000
            pipeline.flush()

            assertThat(spans.single().dwellMs).isEqualTo(4_000)
            assertThat(sessionRows.rows.values.single().endedAtMs).isEqualTo(4_000)
        }

    @Test
    fun `a refused surface opens no session and saves nothing`() =
        runTest {
            show(directInbox(0))
            show(directInbox(500))

            assertThat(sessionRows.rows).isEmpty()
            assertThat(spans).isEmpty()
        }

    // P0-3: time away from the player is not watch time.

    @Test
    fun `time in another app is not watch time`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 5_000)
            tick(6_000, rootPackage = "com.whatsapp")
            show(reel("bob", 1_205_000))

            val alice = spans.single { it.contentHash == key("alice") }
            assertThat(alice.dwellMs).isEqualTo(5_000)
            assertThat(alice.exitAt).isEqualTo(Instant.ofEpochMilli(5_000))
        }

    @Test
    fun `a refused screen pauses the reel, and the same reel back within 30 s resumes it`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 5_000)
            show(directInbox(5_500))
            show(directInbox(15_000))
            watch("alice", fromMs = 20_000, toMs = 30_000)
            show(reel("bob", 30_000))

            val alice = spans.filter { it.contentHash == key("alice") }
            assertThat(alice).hasSize(1)
            assertThat(alice.single().dwellMs).isEqualTo(15_000)
        }

    @Test
    fun `away from the player for over 30 s ends the sitting where the reel was last seen`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 5_000)
            show(directInbox(6_000))
            ticks(fromMs = 8_000, toMs = 40_000)

            assertThat(spans.single().dwellMs).isEqualTo(5_000)
            assertThat(sessionRows.rows.values.single().endedAtMs).isEqualTo(5_000)
        }

    // P0-4: a scroll that stays on the same reel does not end it.

    @Test
    fun `a peek that snaps back does not end the reel`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 8_000)
            show(reel("alice", 8_500, A11yEventType.SCROLLED))
            watch("alice", fromMs = 9_000, toMs = 30_000)
            swipe(from = "alice", to = "bob", atMs = 30_000)

            assertThat(spans.single { it.contentHash == key("alice") }.dwellMs).isEqualTo(30_000)
        }

    @Test
    fun `a second scroll delivered after landing does not end the new reel`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 5_000)
            swipe(from = "alice", to = "bob", atMs = 5_000)
            show(reel("bob", 5_700, A11yEventType.SCROLLED))
            watch("bob", fromMs = 6_300, toMs = 35_300)
            swipe(from = "bob", to = "carol", atMs = 35_300)

            assertThat(spans.single { it.contentHash == key("bob") }.dwellMs).isEqualTo(30_000)
        }

    // P1-2: a pause is not watch time, and a long pause does not fake a rewatch.

    @Test
    fun `a pause shown by a stopped position is not watch time and does not split the reel`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 4_000, progressFrom = 0)
            ticks(fromMs = 6_000, toMs = 94_000)
            show(reel("alice", 94_000, progress = 4))
            watch("alice", fromMs = 95_000, toMs = 99_000, progressFrom = 5)
            swipe(from = "alice", to = "bob", atMs = 99_000)

            val alice = spans.filter { it.contentHash == key("alice") }
            assertThat(alice).hasSize(1)
            // Nine seconds played; the pause adds no more than the stall margin.
            assertThat(alice.single().dwellMs).isAtLeast(9_000)
            assertThat(alice.single().dwellMs).isAtMost(12_000)
        }

    @Test
    fun `without a position, a pause under three minutes is one viewing, not a rewatch`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 4_000)
            ticks(fromMs = 6_000, toMs = 94_000)
            watch("alice", fromMs = 94_000, toMs = 99_000)
            swipe(from = "alice", to = "bob", atMs = 99_000)

            val alice = spans.filter { it.contentHash == key("alice") }
            assertThat(alice).hasSize(1)
            assertThat(alice.single().dwellMs).isEqualTo(99_000)
        }

    @Test
    fun `without a position, the clock stops three minutes after the last event`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 4_000)
            ticks(fromMs = 6_000, toMs = 300_000)
            watch("alice", fromMs = 300_000, toMs = 305_000)
            swipe(from = "alice", to = "bob", atMs = 305_000)

            val alice = spans.filter { it.contentHash == key("alice") }
            assertThat(alice).hasSize(1)
            assertThat(alice.single().dwellMs).isEqualTo(4_000 + 180_000 + 5_000)
        }

    // P1-1: a snapshot queued before Stop or screen-off cannot open a sitting afterwards.

    @Test
    fun `a snapshot queued before Stop is dropped instead of opening a phantom sitting`() =
        runTest {
            val beforeStop = pipeline.generation
            watch("alice", fromMs = 0, toMs = 2_000)
            nowMs = 3_000
            pipeline.flush()
            // Harvested before Stop, consumed after the flush.
            pipeline.accept(CaptureInput.Snapshot(reel("alice", 2_500), beforeStop))
            show(reel("bob", 36_000_000))
            nowMs = 36_005_000
            pipeline.flush()

            assertThat(spans.map { it.contentHash }).containsExactly(key("alice"), key("bob")).inOrder()
            assertThat(spans.maxOf { it.dwellMs }).isLessThan(60_000)
            assertThat(sessionRows.rows).hasSize(2)
        }

    // P1-17: a process death must not leave a sitting in progress forever.

    @Test
    fun `connecting after a process death closes the stranded sitting at its last reel`() =
        runTest {
            val stranded = SessionId.new()
            sessionRows.rows[stranded] =
                CaptureSession(
                    id = stranded,
                    sourceApp = SourceApp.INSTAGRAM_REELS,
                    packageName = IG,
                    startedAtMs = 1_000,
                    endedAtMs = null,
                    reelCount = 2,
                )
            sessionRows.lastExitMs[stranded] = 41_000

            pipeline.recoverStaleSessions()

            assertThat(sessionRows.rows.getValue(stranded).endedAtMs).isEqualTo(41_000)
        }

    @Test
    fun `recovery never closes the sitting that is open now`() =
        runTest {
            watch("alice", fromMs = 0, toMs = 2_000)

            pipeline.recoverStaleSessions()

            assertThat(sessionRows.rows.values.single().endedAtMs).isNull()
        }

    /** The player showing [creator]'s reel once a second, both ends included. */
    private suspend fun watch(
        creator: String,
        fromMs: Long,
        toMs: Long,
        progressFrom: Int? = null,
    ) {
        var at = fromMs
        var progress = progressFrom
        while (at <= toMs) {
            show(reel(creator, at, progress = progress))
            at += 1_000
            progress = progress?.plus(1)
        }
    }

    /** A swipe: the scroll on [from]'s reel, then [to]'s reel landing 300 ms later. */
    private suspend fun swipe(
        from: String,
        to: String,
        atMs: Long,
    ) {
        show(reel(from, atMs, A11yEventType.SCROLLED))
        show(reel(to, atMs + 300))
    }

    private suspend fun show(snapshot: CaptureSnapshot) {
        nowMs = maxOf(nowMs, snapshot.timestampMs)
        pipeline.accept(CaptureInput.Snapshot(snapshot, pipeline.generation))
    }

    private suspend fun tick(
        atMs: Long,
        rootPackage: String? = IG,
    ) {
        nowMs = maxOf(nowMs, atMs)
        pipeline.accept(CaptureInput.PresenceTick(atMs, rootPackage, pipeline.generation))
    }

    /** Presence ticks every two seconds, as the service sends them while a sitting is open. */
    private suspend fun ticks(
        fromMs: Long,
        toMs: Long,
    ) {
        var at = fromMs
        while (at <= toMs) {
            tick(at)
            at += 2_000
        }
    }

    private fun key(creator: String) = "key-$creator"

    private fun reel(
        creator: String,
        atMs: Long,
        type: A11yEventType = A11yEventType.WINDOW_CONTENT,
        progress: Int? = null,
    ) = CaptureSnapshot(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        packageName = IG,
        eventType = type,
        fields =
            listOfNotNull(
                NodeField(viewId = "$IG:id/clips_video_container", contentDesc = "Reel by $creator"),
                NodeField(viewId = "$IG:id/clips_author_username", text = creator),
                progress?.let { NodeField(viewId = "$IG:id/clips_progress", contentDesc = "$it seconds of 30") },
            ),
        timestampMs = atMs,
        sessionId = SessionId.new(),
    )

    private fun directInbox(atMs: Long) =
        CaptureSnapshot(
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = IG,
            eventType = A11yEventType.WINDOW_CONTENT,
            fields = listOf(NodeField(viewId = "$IG:id/direct_inbox", text = "Chats")),
            timestampMs = atMs,
            sessionId = SessionId.new(),
        )

    /** Keys a reel by the author the test put on screen, and reads the position when one is shown. */
    private object TestAdapter : CaptureAdapter {
        override val manifest =
            AdapterManifest(id = "test", version = 1, supportedApps = setOf(SourceApp.INSTAGRAM_REELS))

        override fun supports(sourceApp: SourceApp): Boolean = sourceApp == SourceApp.INSTAGRAM_REELS

        override fun observe(snapshot: CaptureSnapshot): ReelObservation? {
            val creator = snapshot.byViewIdSuffix("clips_author_username")?.value ?: return null
            return ReelObservation(
                sourceApp = snapshot.sourceApp,
                sessionId = snapshot.sessionId,
                atMs = snapshot.timestampMs,
                creatorHandle = creator,
                caption = "caption by $creator",
                isBoundary = true,
                boundaryKey = "key-$creator",
                watchedSeconds =
                    snapshot.byViewIdSuffix("clips_progress")?.value?.substringBefore(' ')?.toIntOrNull(),
            )
        }
    }

    private object TestRegistry : AdapterRegistry {
        override fun adapterFor(sourceApp: SourceApp): CaptureAdapter? = TestAdapter.takeIf { it.supports(sourceApp) }
    }

    /** The production segmenter's routing (one state machine per session) without its telemetry. */
    private class TestSegmenter : Segmenter {
        private val machines = mutableMapOf<SessionId, ReelStateMachine>()

        override fun onEvent(
            sessionId: SessionId,
            event: RawEvent,
        ): WatchSpan? = machines.getOrPut(sessionId) { ReelStateMachine(sessionId) }.onEvent(event)

        override fun endSession(
            sessionId: SessionId,
            at: Instant,
        ): WatchSpan? = machines.remove(sessionId)?.flush(at)
    }

    private class FakeSessionRepository : SessionRepository {
        val rows = linkedMapOf<SessionId, CaptureSession>()

        /** The exit of each session's last saved reel, which the real query reads from the span table. */
        val lastExitMs = mutableMapOf<SessionId, Long>()

        override suspend fun closeStale(keepOpen: SessionId?): AppResult<Int> {
            val stale = rows.values.filter { it.endedAtMs == null && it.id != keepOpen }
            stale.forEach { rows[it.id] = it.copy(endedAtMs = lastExitMs[it.id] ?: it.startedAtMs) }
            return stale.size.asSuccess()
        }

        override suspend fun start(session: CaptureSession): AppResult<Unit> {
            rows.putIfAbsent(session.id, session)
            return Unit.asSuccess()
        }

        override suspend fun end(
            id: SessionId,
            endedAtMs: Long,
        ): AppResult<Unit> {
            rows[id]?.let { rows[id] = it.copy(endedAtMs = endedAtMs) }
            return Unit.asSuccess()
        }

        override suspend fun incrementReelCount(id: SessionId): AppResult<Unit> = Unit.asSuccess()

        override fun observeRecent(limit: Int): Flow<List<CaptureSession>> = flowOf(rows.values.toList())

        override suspend fun count(): Long = rows.size.toLong()
    }

    private object NoTelemetry : TelemetryBus {
        override fun emit(event: TelemetryEvent) {}

        override val events: Flow<TelemetryEvent> = emptyFlow()
    }

    private object SilentLogger : MuninLogger {
        override fun d(
            tag: String,
            message: String,
        ) {}

        override fun i(
            tag: String,
            message: String,
        ) {}

        override fun w(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) {}

        override fun e(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) {}
    }

    private companion object {
        const val IG = "com.instagram.android"
    }
}
