package app.munin.segmenter

import app.munin.core.model.FrameRef
import app.munin.core.model.InteractionKind
import app.munin.core.model.NodeSnapshot
import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class ReelStateMachineTest {
    private val app = SourceApp.INSTAGRAM_REELS
    private val session = SessionId.new()
    private var counter = 0

    /** Deterministic ids so assertions are stable. */
    private fun machine(config: SegmenterConfig = SegmenterConfig.DEFAULT) =
        ReelStateMachine(
            sessionId = session,
            config = config,
            idFactory = { WatchSpanId("0198000${counter++}-0000-7000-8000-000000000000") },
        )

    private fun t(ms: Long): Instant = Instant.ofEpochMilli(ms)

    private fun content(
        atMs: Long,
        hash: String,
        creator: String? = null,
    ) = RawEvent.ContentAppeared(
        t(atMs),
        app,
        contentHash = hash,
        node =
            creator?.let {
                NodeSnapshot(creatorHandle = it)
            },
    )

    private fun seen(
        atMs: Long,
        hash: String,
        progress: Int? = null,
    ) = RawEvent.PlayerSeen(t(atMs), app, contentHash = hash, progressSeconds = progress)

    private fun frame(
        atMs: Long,
        phash: String,
    ) = RawEvent.FrameSampled(t(atMs), app, frame = FrameRef(0, t(atMs)), perceptualHash = phash)

    private fun scroll(
        atMs: Long,
        velocity: Float,
    ) = RawEvent.Scroll(t(atMs), app, dx = 0, dy = -800, velocity = velocity)

    /** A real swipe: the scroll marks a possible exit, then the next reel lands and closes the open one. */
    private fun swipe(
        m: ReelStateMachine,
        atMs: Long,
        velocity: Float,
    ): WatchSpan? {
        assertThat(m.onEvent(scroll(atMs, velocity))).isNull()
        return m.onEvent(content(atMs + 300, "next-$atMs"))
    }

    @Test
    fun `a dwelled reel closed by a swipe emits one span with correct dwell`() {
        val m = machine()
        assertThat(m.onEvent(content(0, "reelA"))).isNull()
        assertThat(m.onEvent(frame(500, "h1"))).isNull() // confirms dwell (past 350ms)
        val span = swipe(m, 5_000, velocity = 1_200f)
        assertThat(span).isNotNull()
        assertThat(span!!.contentHash).isEqualTo("reelA")
        assertThat(span.dwellMs).isEqualTo(5_000)
        assertThat(span.exitAt).isEqualTo(t(5_000))
        assertThat(span.exitVelocity).isEqualTo(1_200f)
    }

    @Test
    fun `new content closes the prior reel and opens the next — one boundary, no phantom`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        m.onEvent(frame(500, "h1"))
        val closed = m.onEvent(content(6_000, "reelB")) // swipe landed on a new reel
        assertThat(closed).isNotNull()
        assertThat(closed!!.contentHash).isEqualTo("reelA")
        // reelB is now open; closing it yields the second span.
        val second = m.flush(t(9_000))
        assertThat(second!!.contentHash).isEqualTo("reelB")
    }

    @Test
    fun `content flicked past before it stabilizes mints no phantom span`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        // A different hash arrives within enterStabilityMs (350ms) — a fly-by or a boundary-key
        // re-render, NOT a watched reel. No span should be emitted for reelA.
        assertThat(m.onEvent(content(200, "reelB"))).isNull()
        // reelB is now the open segment; a real swipe later closes it with dwell measured from 200.
        val span = swipe(m, 5_000, velocity = 1_000f)
        assertThat(span!!.contentHash).isEqualTo("reelB")
        assertThat(span.dwellMs).isEqualTo(4_800)
    }

    @Test
    fun `a burst of fast skips yields only the finally-dwelled reel`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        assertThat(m.onEvent(content(100, "reelB"))).isNull()
        assertThat(m.onEvent(content(200, "reelC"))).isNull()
        assertThat(m.onEvent(content(300, "reelD"))).isNull()
        val span = swipe(m, 6_000, velocity = 1_000f)
        assertThat(span!!.contentHash).isEqualTo("reelD")
    }

    @Test
    fun `a real watch closed by landing on a new reel still emits (time-based, not frame-based)`() {
        // No frames sampled (production reality) — the prior reel must still close on the next reel.
        val m = machine()
        m.onEvent(content(0, "reelA"))
        val closed = m.onEvent(content(4_000, "reelB")) // 4s watched, no frames
        assertThat(closed).isNotNull()
        assertThat(closed!!.contentHash).isEqualTo("reelA")
        assertThat(closed.dwellMs).isEqualTo(4_000)
    }

    @Test
    fun `a scroll alone never closes the reel, and the same reel seen again clears it`() {
        val m = machine()
        m.onEvent(seen(0, "reelA"))
        // A peek: the swipe starts, then snaps back and the same reel is read again.
        assertThat(m.onEvent(scroll(100, velocity = 300f))).isNull()
        assertThat(m.onEvent(seen(1_000, "reelA"))).isNull()
        // The real swipe: its scroll is the exit once a different reel lands.
        assertThat(m.onEvent(scroll(3_000, velocity = 900f))).isNull()
        val span = m.onEvent(seen(3_300, "reelB"))!!
        assertThat(span.contentHash).isEqualTo("reelA")
        assertThat(span.dwellMs).isEqualTo(3_000)
        assertThat(span.exitVelocity).isEqualTo(900f)
    }

    @Test
    fun `time off screen is not watch time, and the same reel resumes within the window`() {
        val m = machine()
        m.onEvent(seen(0, "reelA"))
        m.onEvent(seen(5_000, "reelA"))
        m.onEvent(RawEvent.PlayerLost(t(5_500), app))
        assertThat(m.onEvent(seen(20_000, "reelA"))).isNull()
        m.onEvent(seen(30_000, "reelA"))
        val span = m.onEvent(seen(30_000, "reelB"))!!
        assertThat(span.contentHash).isEqualTo("reelA")
        assertThat(span.dwellMs).isEqualTo(15_000)
    }

    @Test
    fun `a reel back after the resume window is a new viewing, closed where it was last seen`() {
        val m = machine()
        m.onEvent(seen(0, "reelA"))
        m.onEvent(seen(4_000, "reelA"))
        m.onEvent(RawEvent.PlayerLost(t(4_500), app))
        val first = m.onEvent(seen(40_000, "reelA"))!!
        assertThat(first.dwellMs).isEqualTo(4_000)
        assertThat(first.exitAt).isEqualTo(t(4_000))
        assertThat(m.flush(t(41_000))!!.dwellMs).isEqualTo(1_000)
    }

    @Test
    fun `a player position that stops moving stops the clock until it moves again`() {
        val m = machine()
        m.onEvent(seen(0, "reelA", progress = 0))
        m.onEvent(seen(1_000, "reelA", progress = 1))
        m.onEvent(seen(2_000, "reelA", progress = 2))
        m.onEvent(RawEvent.PlayerInFront(t(10_000), app))
        m.onEvent(seen(60_000, "reelA", progress = 2))
        m.onEvent(seen(61_000, "reelA", progress = 3))
        m.onEvent(seen(62_000, "reelA", progress = 4))
        val span = m.onEvent(seen(62_000, "reelB"))!!
        // Two seconds played, the stall margin, then one more second after it moved again.
        assertThat(span.dwellMs).isEqualTo(2_000 + SegmenterConfig.DEFAULT.progressStallMs + 1_000)
    }

    @Test
    fun `a fast-skipped reel is bucketed SKIPPED`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        val span = swipe(m, 600, velocity = 3_000f) // under skipMaxDwellMs (1000)
        assertThat(span!!.attention.dwellBucket.name).isEqualTo("SKIPPED")
    }

    @Test
    fun `a repeating perceptual-hash period counts a loop and flags replay`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        // Frames cycle h1,h2,h3 then repeat h1,h2 → one full period repeat = a loop.
        m.onEvent(frame(400, "h1"))
        m.onEvent(frame(800, "h2"))
        m.onEvent(frame(1_200, "h3"))
        m.onEvent(frame(1_600, "h1")) // h1 seen again after others → loop++
        m.onEvent(frame(2_000, "h2"))
        val span = swipe(m, 6_000, velocity = 1_000f)
        assertThat(span!!.loopCount).isAtLeast(1)
        assertThat(span.wasReplayed).isTrue()
    }

    @Test
    fun `interactions are recorded and set the interacted flag`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        m.onEvent(frame(500, "h1"))
        m.onEvent(RawEvent.Interaction(t(2_000), app, InteractionKind.LIKE))
        val span = swipe(m, 5_000, velocity = 1_000f)
        assertThat(span!!.interacted).isTrue()
        assertThat(span.interactions).contains(InteractionKind.LIKE)
    }

    @Test
    fun `leaving the feed app closes the open reel`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        m.onEvent(frame(500, "h1"))
        val span = m.onEvent(RawEvent.WindowChanged(t(4_000), app, packageName = "com.android.launcher"))
        assertThat(span).isNotNull()
        assertThat(span!!.dwellMs).isEqualTo(4_000)
    }

    @Test
    fun `screen off closes the open reel`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        val span = m.onEvent(RawEvent.Sensor(t(3_000), app, motion = 0.1f, screenOn = false))
        assertThat(span).isNotNull()
    }

    @Test
    fun `flush with no open reel returns null`() {
        assertThat(machine().flush(t(1_000))).isNull()
    }

    @Test
    fun `creator handle from the node snapshot is carried onto the span`() {
        val m = machine()
        m.onEvent(content(0, "reelA", creator = "@chef"))
        val span = swipe(m, 4_000, velocity = 1_000f)
        assertThat(span!!.creatorHandle).isEqualTo("@chef")
    }

    @Test
    fun `longer dwell yields a higher-or-equal attention score (monotonic)`() {
        fun scoreFor(dwellMs: Long): Float {
            counter = 0
            val m = machine()
            m.onEvent(content(0, "reelA"))
            m.onEvent(frame(400, "h1"))
            return swipe(m, dwellMs, velocity = 1_000f)!!.attention.score
        }
        val short = scoreFor(1_500)
        val medium = scoreFor(8_000)
        val long = scoreFor(20_000)
        assertThat(medium).isAtLeast(short)
        assertThat(long).isAtLeast(medium)
    }

    @Test
    fun `spans belong to the machine's session`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        val span: WatchSpan = swipe(m, 3_000, velocity = 1_000f)!!
        assertThat(span.sessionId).isEqualTo(session)
    }

    @Test
    fun `a reading of the open reel refines its fingerprint, creator and caption`() {
        val m = machine()
        m.onEvent(
            RawEvent.PlayerSeen(t(0), app, contentHash = "reel-1", node = NodeSnapshot("chef"), fingerprint = null),
        )
        m.onEvent(
            RawEvent.PlayerSeen(
                t(1_000),
                app,
                contentHash = "reel-1",
                node = NodeSnapshot("chef", "Crispy noodles"),
                fingerprint = "fp-noodles",
            ),
        )
        val span = m.onEvent(seen(5_000, "reel-2"))

        assertThat(span?.contentHash).isEqualTo("fp-noodles")
        assertThat(span?.captionText).isEqualTo("Crispy noodles")
        assertThat(span?.dwellMs).isEqualTo(5_000)
    }

    @Test
    fun `a reel with no fingerprint closes with none`() {
        val m = machine()
        m.onEvent(
            RawEvent.PlayerSeen(t(0), app, contentHash = "reel-1", node = NodeSnapshot("chef"), fingerprint = null),
        )
        m.onEvent(RawEvent.PlayerSeen(t(2_000), app, contentHash = "reel-1", fingerprint = null))
        val span = m.onEvent(seen(4_000, "reel-2"))

        assertThat(span?.contentHash).isNull()
        assertThat(span?.creatorHandle).isEqualTo("chef")
    }
}
