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

    private fun frame(
        atMs: Long,
        phash: String,
    ) = RawEvent.FrameSampled(t(atMs), app, frame = FrameRef(0, t(atMs)), perceptualHash = phash)

    private fun scroll(
        atMs: Long,
        velocity: Float,
    ) = RawEvent.Scroll(t(atMs), app, dx = 0, dy = -800, velocity = velocity)

    @Test
    fun `a dwelled reel closed by a swipe emits one span with correct dwell`() {
        val m = machine()
        assertThat(m.onEvent(content(0, "reelA"))).isNull()
        assertThat(m.onEvent(frame(500, "h1"))).isNull() // confirms dwell (past 350ms)
        val span = m.onEvent(scroll(5_000, velocity = 1_200f))
        assertThat(span).isNotNull()
        assertThat(span!!.contentHash).isEqualTo("reelA")
        assertThat(span.dwellMs).isEqualTo(5_000)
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
        val span = m.onEvent(scroll(5_000, velocity = 1_000f))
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
        val span = m.onEvent(scroll(6_000, velocity = 1_000f))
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
    fun `micro-scroll right after landing does not close the reel (debounce)`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        // Scroll within exitDebounceMs (150ms) — jitter, ignored.
        assertThat(m.onEvent(scroll(100, velocity = 300f))).isNull()
        // A real swipe later does close it.
        assertThat(m.onEvent(scroll(3_000, velocity = 900f))).isNotNull()
    }

    @Test
    fun `a fast-skipped reel is bucketed SKIPPED`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        val span = m.onEvent(scroll(600, velocity = 3_000f)) // under skipMaxDwellMs (1000)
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
        val span = m.onEvent(scroll(6_000, velocity = 1_000f))
        assertThat(span!!.loopCount).isAtLeast(1)
        assertThat(span.wasReplayed).isTrue()
    }

    @Test
    fun `interactions are recorded and set the interacted flag`() {
        val m = machine()
        m.onEvent(content(0, "reelA"))
        m.onEvent(frame(500, "h1"))
        m.onEvent(RawEvent.Interaction(t(2_000), app, InteractionKind.LIKE))
        val span = m.onEvent(scroll(5_000, velocity = 1_000f))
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
        val span = m.onEvent(scroll(4_000, velocity = 1_000f))
        assertThat(span!!.creatorHandle).isEqualTo("@chef")
    }

    @Test
    fun `longer dwell yields a higher-or-equal attention score (monotonic)`() {
        fun scoreFor(dwellMs: Long): Float {
            counter = 0
            val m = machine()
            m.onEvent(content(0, "reelA"))
            m.onEvent(frame(400, "h1"))
            return m.onEvent(scroll(dwellMs, velocity = 1_000f))!!.attention.score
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
        val span: WatchSpan = m.onEvent(scroll(3_000, velocity = 1_000f))!!
        assertThat(span.sessionId).isEqualTo(session)
    }
}
