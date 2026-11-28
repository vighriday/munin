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
import app.munin.recorder.ReelKey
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
 * Which reel Munin thinks it is reading (audit P0-6, P0-10, P1-6 and S3), end to end through
 * [CapturePipeline]: the real gates, identity, bridge and reel state machine. The adapter reads the
 * creator and caption the way the Instagram adapter does and keys them with the real [ReelKey].
 */
class CaptureIdentityTest {
    private var nowMs = 0L
    private val spans = mutableListOf<WatchSpan>()

    private val pipeline =
        CapturePipeline(
            registry = CaptionRegistry,
            segmenter = TestSegmenter(),
            spanSink = { span -> spans += span },
            sessionRepository = NoSessions,
            telemetry = NoTelemetry,
            actionInventory = ActionInventoryHolder(),
            clock =
                object : MuninClock {
                    override fun now(): Instant = Instant.ofEpochMilli(nowMs)
                },
            logger = SilentLogger,
        )

    // ── P0-6: different reels must not merge ──

    @Test
    fun `captionless reels by one creator stay separate reels`() =
        runTest {
            watch("chef", null, fromMs = 0, toMs = 5_000)
            swipe("chef", null, "chef", null, atMs = 5_000)
            watch("chef", null, fromMs = 6_000, toMs = 10_000)
            swipe("chef", null, "chef", null, atMs = 10_000)
            watch("chef", null, fromMs = 11_000, toMs = 15_000)
            swipe("chef", null, "other", "Something else entirely", atMs = 15_000)

            assertThat(spans.filter { it.creatorHandle == "chef" }).hasSize(3)
        }

    @Test
    fun `a reel known only by its creator carries no fingerprint`() =
        runTest {
            watch("chef", null, fromMs = 0, toMs = 5_000)
            swipe("chef", null, "other", "Something else entirely", atMs = 5_000)

            assertThat(spans.single { it.creatorHandle == "chef" }.contentHash).isNull()
        }

    @Test
    fun `two reels sharing a 60-character opening stay apart`() =
        runTest {
            val opening = "Day 1 of cooking every pasta shape in the world, starting with"
            watch("chef", "$opening carbonara", fromMs = 0, toMs = 5_000)
            swipe("chef", "$opening carbonara", "chef", "$opening cacio e pepe", atMs = 5_000)
            watch("chef", "$opening cacio e pepe", fromMs = 6_000, toMs = 10_000)
            swipe("chef", "$opening cacio e pepe", "other", "Something else entirely", atMs = 10_000)

            val chef = spans.filter { it.creatorHandle == "chef" }
            assertThat(chef).hasSize(2)
            assertThat(chef[0].contentHash).isNotEqualTo(chef[1].contentHash)
        }

    @Test
    fun `a caption that renders a moment late stays one reel`() =
        runTest {
            show(reel("chef", null, 0))
            show(reel("chef", null, 500))
            watch("chef", "Crispy garlic noodles", fromMs = 1_000, toMs = 6_000)
            swipe("chef", "Crispy garlic noodles", "other", "Something else entirely", atMs = 6_000)

            val chef = spans.single { it.creatorHandle == "chef" }
            assertThat(chef.captionText).isEqualTo("Crispy garlic noodles")
            assertThat(chef.contentHash).isNotNull()
        }

    @Test
    fun `a true rewatch keeps one fingerprint so it collapses onto one memory`() =
        runTest {
            watch("chef", "Crispy garlic noodles", fromMs = 0, toMs = 5_000)
            swipe("chef", "Crispy garlic noodles", "other", "Something else entirely", atMs = 5_000)
            watch("other", "Something else entirely", fromMs = 6_000, toMs = 40_000)
            swipe("other", "Something else entirely", "chef", "Crispy garlic noodles", atMs = 40_000)
            watch("chef", "Crispy garlic noodles", fromMs = 41_000, toMs = 45_000)
            swipe("chef", "Crispy garlic noodles", "third", "A third reel", atMs = 45_000)

            val chef = spans.filter { it.creatorHandle == "chef" }
            assertThat(chef).hasSize(2)
            assertThat(chef[0].contentHash).isNotNull()
            assertThat(chef[1].contentHash).isEqualTo(chef[0].contentHash)
        }

    // ── P0-10: an overlay never becomes the caption ──

    @Test
    fun `text that appears over a playing reel does not replace its caption or split it`() =
        runTest {
            watch("chef", "Crispy garlic noodles", fromMs = 0, toMs = 4_000)
            watch(
                "chef",
                "Somebody else's very long comment about the noodles and their own life",
                fromMs = 5_000,
                toMs = 9_000,
            )
            swipe("chef", "Crispy garlic noodles", "other", "Something else entirely", atMs = 9_000)

            val chef = spans.single { it.creatorHandle == "chef" }
            assertThat(chef.captionText).isEqualTo("Crispy garlic noodles")
            assertThat(chef.dwellMs).isEqualTo(9_000)
        }

    // ── P1-6: "… more" and an expanded caption ──

    @Test
    fun `the more expander is never stored`() =
        runTest {
            watch("chef", "Crispy garlic noodles… more", fromMs = 0, toMs = 5_000)
            swipe("chef", "Crispy garlic noodles… more", "other", "Something else entirely", atMs = 5_000)

            assertThat(spans.single { it.creatorHandle == "chef" }.captionText).isEqualTo("Crispy garlic noodles")
        }

    @Test
    fun `expanding a caption keeps one reel and stores the text the user revealed`() =
        runTest {
            val full = "Crispy garlic noodles with chilli oil, ready in fifteen minutes"
            watch("chef", "Crispy garlic noodles… more", fromMs = 0, toMs = 4_000)
            watch("chef", full, fromMs = 5_000, toMs = 9_000)
            swipe("chef", full, "other", "Something else entirely", atMs = 9_000)

            val chef = spans.single { it.creatorHandle == "chef" }
            assertThat(chef.captionText).isEqualTo(full)
            assertThat(chef.dwellMs).isEqualTo(9_000)
        }

    // ── S3: a reel opened from a chat ──

    @Test
    fun `after a chat screen, the reel it opens is not captured until the user swipes on`() =
        runTest {
            show(directThread(0))
            watch("friendreel", "Shared with me in a chat", fromMs = 500, toMs = 5_000)
            swipe("friendreel", "Shared with me in a chat", "chef", "Crispy garlic noodles", atMs = 5_000)
            watch("chef", "Crispy garlic noodles", fromMs = 6_000, toMs = 10_000)
            swipe("chef", "Crispy garlic noodles", "other", "Something else entirely", atMs = 10_000)

            assertThat(spans.map { it.creatorHandle }).doesNotContain("friendreel")
            assertThat(spans.map { it.creatorHandle }).contains("chef")
        }

    // ── helpers ──

    private suspend fun watch(
        creator: String,
        caption: String?,
        fromMs: Long,
        toMs: Long,
    ) {
        var at = fromMs
        while (at <= toMs) {
            show(reel(creator, caption, at))
            at += 1_000
        }
    }

    /** A swipe: a scroll on the reel being left, then the next reel landing 300 ms later. */
    private suspend fun swipe(
        fromCreator: String,
        fromCaption: String?,
        toCreator: String,
        toCaption: String?,
        atMs: Long,
    ) {
        show(reel(fromCreator, fromCaption, atMs, A11yEventType.SCROLLED))
        show(reel(toCreator, toCaption, atMs + 300))
    }

    private suspend fun show(snapshot: CaptureSnapshot) {
        nowMs = maxOf(nowMs, snapshot.timestampMs)
        pipeline.accept(CaptureInput.Snapshot(snapshot, pipeline.generation))
    }

    private fun reel(
        creator: String,
        caption: String?,
        atMs: Long,
        type: A11yEventType = A11yEventType.WINDOW_CONTENT,
    ) = CaptureSnapshot(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        packageName = IG,
        eventType = type,
        fields =
            listOfNotNull(
                NodeField(viewId = "$IG:id/clips_video_container", contentDesc = "Reel by $creator"),
                NodeField(viewId = "$IG:id/clips_author_username", text = creator),
                caption?.let { NodeField(viewId = "$IG:id/clips_caption", text = it) },
            ),
        timestampMs = atMs,
        sessionId = SessionId.new(),
    )

    private fun directThread(atMs: Long) =
        CaptureSnapshot(
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = IG,
            eventType = A11yEventType.WINDOW_CONTENT,
            fields = listOf(NodeField(viewId = "$IG:id/direct_thread_toolbar", text = "Weekend plans")),
            timestampMs = atMs,
            sessionId = SessionId.new(),
        )

    /** Reads creator and caption by id and keys them with the production [ReelKey], like the real adapters. */
    private object CaptionAdapter : CaptureAdapter {
        override val manifest =
            AdapterManifest(id = "caption-test", version = 1, supportedApps = setOf(SourceApp.INSTAGRAM_REELS))

        override fun supports(sourceApp: SourceApp): Boolean = sourceApp == SourceApp.INSTAGRAM_REELS

        override fun observe(snapshot: CaptureSnapshot): ReelObservation? {
            val creator = snapshot.byViewIdSuffix("clips_author_username")?.value ?: return null
            val caption = snapshot.byViewIdSuffix("clips_caption")?.value
            val key = ReelKey.ofNormalized(creator, caption)
            return ReelObservation(
                sourceApp = snapshot.sourceApp,
                sessionId = snapshot.sessionId,
                atMs = snapshot.timestampMs,
                creatorHandle = creator,
                caption = caption,
                isBoundary = key != null,
                boundaryKey = key,
            )
        }
    }

    private object CaptionRegistry : AdapterRegistry {
        override fun adapterFor(sourceApp: SourceApp): CaptureAdapter? =
            CaptionAdapter.takeIf { it.supports(sourceApp) }
    }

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

    private object NoSessions : SessionRepository {
        override suspend fun closeStale(keepOpen: SessionId?): AppResult<Int> = 0.asSuccess()

        override suspend fun start(session: CaptureSession): AppResult<Unit> = Unit.asSuccess()

        override suspend fun end(
            id: SessionId,
            endedAtMs: Long,
        ): AppResult<Unit> = Unit.asSuccess()

        override suspend fun incrementReelCount(id: SessionId): AppResult<Unit> = Unit.asSuccess()

        override fun observeRecent(limit: Int): Flow<List<CaptureSession>> = flowOf(emptyList())

        override suspend fun count(): Long = 0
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
