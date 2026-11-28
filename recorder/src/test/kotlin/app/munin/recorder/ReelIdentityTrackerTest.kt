package app.munin.recorder

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Reel identity from pager pages, creators and the caption lock, with no device. */
class ReelIdentityTrackerTest {
    private val tracker = ReelIdentityTracker()
    private val session = SessionId.new()

    private fun obs(
        creator: String?,
        caption: String?,
        atMs: Long,
    ) = ReelObservation(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        sessionId = session,
        atMs = atMs,
        creatorHandle = creator,
        caption = caption,
        isBoundary = true,
        boundaryKey = ReelKey.ofNormalized(creator, caption),
    )

    private fun read(
        creator: String?,
        caption: String?,
        atMs: Long,
        type: A11yEventType = A11yEventType.WINDOW_CONTENT,
        page: Int? = null,
    ) = tracker.identify(obs(creator, caption, atMs), type, page)

    @Test
    fun `a settled page change is a new reel even when everything on screen reads the same`() {
        val first = read("chef", "Day 1 of the pasta series… more", 0, A11yEventType.SCROLLED, page = 4)
        read("chef", "Day 1 of the pasta series… more", 1_000)
        val second = read("chef", "Day 1 of the pasta series… more", 5_000, A11yEventType.SCROLLED, page = 5)

        assertThat(second.reelId).isNotEqualTo(first.reelId)
        // The two read the same, so the second's fingerprint cannot tell them apart and is withheld.
        assertThat(first.boundaryKey).isNotNull()
        assertThat(second.boundaryKey).isNull()
    }

    @Test
    fun `swiping back to a known page is that reel again`() {
        val first = read("chef", "Crispy noodles", 0, A11yEventType.SCROLLED, page = 4)
        read("other", "Something else", 5_000, A11yEventType.SCROLLED, page = 5)
        val back = read("chef", "Crispy noodles", 9_000, A11yEventType.SCROLLED, page = 4)

        assertThat(back.boundaryKey).isEqualTo(first.boundaryKey)
    }

    @Test
    fun `with pages reported, a scroll that settles nowhere does not reopen identity`() {
        val first = read("chef", "Crispy noodles", 0, A11yEventType.SCROLLED, page = 4)
        val midSwipe = read("chef", "Crispy noodles", 3_000, A11yEventType.SCROLLED)
        val overlay = read("chef", "A stranger's comment that is much longer than the caption", 3_500)

        assertThat(midSwipe.isBoundary).isFalse()
        assertThat(overlay.reelId).isEqualTo(first.reelId)
        assertThat(overlay.caption).isEqualTo("Crispy noodles")
    }

    @Test
    fun `the caption may change only in the first two seconds, then only grow`() {
        val opened = read("chef", "Crispy", 0)
        val early = read("chef", "Crispy garlic noodles… more", 1_500)
        val overlay = read("chef", "Dislike this video", 3_000)
        val expanded = read("chef", "Crispy garlic noodles with chilli oil", 4_000)

        assertThat(early.reelId).isEqualTo(opened.reelId)
        assertThat(early.caption).isEqualTo("Crispy garlic noodles")
        assertThat(overlay.caption).isEqualTo("Crispy garlic noodles")
        assertThat(expanded.caption).isEqualTo("Crispy garlic noodles with chilli oil")
        assertThat(expanded.boundaryKey).isEqualTo(early.boundaryKey)
    }

    @Test
    fun `a new creator is a new reel without any scroll`() {
        val first = read("chef", "Crispy noodles", 0)
        val next = read("baker", "Sourdough at home", 4_000)

        assertThat(next.reelId).isNotEqualTo(first.reelId)
        assertThat(next.caption).isEqualTo("Sourdough at home")
    }

    @Test
    fun `back from another screen, the same creator with no caption is the same reel`() {
        val first = read("chef", null, 0)
        tracker.playerLost()
        val back = read("chef", null, 9_000)

        assertThat(back.reelId).isEqualTo(first.reelId)
        assertThat(back.boundaryKey).isNull()
    }

    @Test
    fun `after a reset the same content is a new reel`() {
        val first = read("chef", "Crispy noodles", 0)
        tracker.reset()
        val again = read("chef", "Crispy noodles", 60_000)

        assertThat(again.reelId).isNotEqualTo(first.reelId)
        assertThat(again.boundaryKey).isEqualTo(first.boundaryKey)
    }

    @Test
    fun `a pager move is a settled page, or any scroll while pages were never reported`() {
        assertThat(tracker.isPagerMove(A11yEventType.SCROLLED, null)).isTrue()
        assertThat(tracker.isPagerMove(A11yEventType.WINDOW_CONTENT, null)).isFalse()
        read("chef", "Crispy noodles", 0, A11yEventType.SCROLLED, page = 2)
        assertThat(tracker.isPagerMove(A11yEventType.SCROLLED, null)).isFalse()
        assertThat(tracker.isPagerMove(A11yEventType.SCROLLED, 3)).isTrue()
    }
}
