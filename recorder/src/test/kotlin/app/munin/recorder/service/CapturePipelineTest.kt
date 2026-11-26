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
            show(reel("alice", 5_000, A11yEventType.SCROLLED))
            show(reel("bob", 5_300))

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

    /** The player showing [creator]'s reel once a second, inclusive of both ends. */
    private suspend fun watch(
        creator: String,
        fromMs: Long,
        toMs: Long,
        stepMs: Long = 1_000,
    ) {
        var at = fromMs
        while (at <= toMs) {
            show(reel(creator, at))
            at += stepMs
        }
    }

    private suspend fun show(snapshot: CaptureSnapshot) {
        nowMs = maxOf(nowMs, snapshot.timestampMs)
        pipeline.process(snapshot)
    }

    private fun key(creator: String) = "key-$creator"

    private fun reel(
        creator: String,
        atMs: Long,
        type: A11yEventType = A11yEventType.WINDOW_CONTENT,
    ) = CaptureSnapshot(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        packageName = IG,
        eventType = type,
        fields =
            listOf(
                NodeField(viewId = "$IG:id/clips_video_container", contentDesc = "Reel by $creator"),
                NodeField(viewId = "$IG:id/clips_author_username", text = creator),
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

    /** Keys a reel by the author the test put on screen. */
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
