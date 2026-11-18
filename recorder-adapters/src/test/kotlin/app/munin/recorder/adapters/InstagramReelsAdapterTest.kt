package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Fixtures are **SYNTHETIC** — constructed from Instagram's known widget naming and a real
 * capture-scope bug. They are NOT "captured live", and labelling them honestly matters: calling
 * synthetic fixtures real is exactly how a loose capture gate once shipped.
 *
 * These tests prove extraction on a real-shaped player AND fail-closed privacy: any DM/comment/story
 * surface — including a shared reel embedded in a DM — captures nothing.
 */
class InstagramReelsAdapterTest {
    private val adapter = InstagramReelsAdapter()
    private val pkg = "com.instagram.android"

    private fun snapshot(fields: List<NodeField>) =
        CaptureSnapshot(
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = pkg,
            eventType = A11yEventType.WINDOW_CONTENT,
            fields = fields,
            timestampMs = 1_000L,
            sessionId = SessionId.new(),
        )

    private fun id(
        suffix: String,
        text: String? = null,
        desc: String? = null,
    ) = NodeField(viewId = "$pkg:id/$suffix", text = text, contentDesc = desc)

    private fun free(value: String) = NodeField(viewId = null, text = null, contentDesc = value)

    /** A full-screen Reels-player node set (SYNTHETIC): clips_* + "Reel by" desc, no chat markers. */
    private fun reelPlayerFields() =
        listOf(
            id("clips_author_username", text = "sample.creator", desc = "sample.creator"),
            free("SAMPLE 2.0 MAX FREE 🔥 this changes everything for builders"),
            free("Sample Artist · Night Drive (Instrumental) [feat. Guest Vocalist]"),
            id("like_count", text = "Like number is535. View likes", desc = "Like number is535. View likes"),
            id("comment_count", text = "Comment number is808. View comments"),
            id("save_count", text = "Save number is1329"),
            id("repost_count", text = "Reposted 17 times"),
            NodeField(
                viewId = "$pkg:id/clips_media_component",
                text = null,
                contentDesc = "Reel by sample.creator. Double tap to play or pause.",
            ),
        )

    @Test
    fun `extracts creator caption and counts from a real reel player`() {
        val obs = adapter.observe(snapshot(reelPlayerFields()))
        assertThat(obs).isNotNull()
        assertThat(obs!!.creatorHandle).isEqualTo("sample.creator")
        assertThat(obs.caption).contains("SAMPLE 2.0 MAX")
        assertThat(obs.likeCount).isEqualTo(535)
        assertThat(obs.commentCount).isEqualTo(808)
        assertThat(obs.saveCount).isEqualTo(1329)
        assertThat(obs.repostCount).isEqualTo(17)
        assertThat(obs.music).contains("Sample Artist")
    }

    @Test
    fun `marks a boundary with a stable key that changes per reel`() {
        val a = adapter.observe(snapshot(reelPlayerFields()))!!
        assertThat(a.isBoundary).isTrue()
        assertThat(a.boundaryKey).isNotEmpty()

        val different =
            reelPlayerFields().map {
                if (it.viewId?.endsWith("clips_author_username") == true) {
                    id(
                        "clips_author_username",
                        text = "someone.else",
                    )
                } else {
                    it
                }
            }
        val b = adapter.observe(snapshot(different))!!
        assertThat(b.boundaryKey).isNotEqualTo(a.boundaryKey)
    }

    // --- PRIVACY: non-reel surfaces must capture NOTHING ---

    @Test
    fun `home feed (no clips ids) captures nothing`() {
        val feed =
            listOf(
                id("row_feed_photo_profile_name", text = "feedaccount"),
                free("Just some feed post text here that is long enough"),
                id("row_feed_like_count", text = "1,534"),
            )
        assertThat(adapter.observe(snapshot(feed))).isNull()
    }

    @Test
    fun `a stories tray (usernames only, no clips player) captures nothing`() {
        val stories =
            listOf(
                id("username", text = "_.storyuser._"),
                NodeField(viewId = null, text = null, contentDesc = "_.storyuser._'s story, 1 of 27, Unseen."),
                id("username", text = "sample_user_"),
            )
        assertThat(adapter.observe(snapshot(stories))).isNull()
    }

    @Test
    fun `an empty snapshot captures nothing`() {
        assertThat(adapter.observe(snapshot(emptyList()))).isNull()
    }

    // --- THE LEAK REGRESSION: a shared reel inside a DM must capture NOTHING ---

    @Test
    fun `a shared reel embedded in a DM thread captures nothing (friendone leak)`() {
        // Instagram renders a shared reel INSIDE the chat using the same clips_* widgets. The old
        // suffix-only gate admitted this and scraped the message body as a caption. Must be null now.
        val dmWithSharedReel =
            listOf(
                id("thread_title", text = "Weekend Plans"),
                id("direct_thread_toolbar"),
                id("message_list"),
                id("clips_author_username", text = "friendone", desc = "friendone"),
                id("clips_media_component", desc = "Reel by friendone. Double tap to play or pause."),
                free("Sam: see you at the gym later"),
                free("· , 5m"),
            )
        assertThat(adapter.observe(snapshot(dmWithSharedReel))).isNull()
    }

    @Test
    fun `a comment sheet over a reel captures nothing`() {
        val commentSheet =
            reelPlayerFields() +
                id("comment_thread_container") +
                id("row_comment", text = "someone: first great video here")
        assertThat(adapter.observe(snapshot(commentSheet))).isNull()
    }

    @Test
    fun `a message-shaped caption is never selected`() {
        // Even if a message line survived into a player tree, a "name: text" node must not be a caption.
        val withMessage =
            reelPlayerFields().filterNot { it.viewId == null } + // drop the real caption node
                free("friendone: see you at the gym later")
        val obs = adapter.observe(snapshot(withMessage))
        // Either null, or (if creator still resolves) the caption must NOT be the message line.
        if (obs != null) {
            assertThat(obs.caption ?: "").doesNotContain("see you at")
        }
    }

    // ── Extraction-quality cases first seen on a real device (values replaced with synthetic ones) ──

    // Build a full-fingerprint reel player (so it passes the surface gate) but override the caption /
    // creator nodes with the given free-text + author, dropping the fixture's own caption/creator.
    private fun playerWith(
        author: String,
        vararg captionCandidates: String,
    ): List<NodeField> =
        reelPlayerFields()
            .filterNot { it.viewId == null } // drop the fixture's real caption + music free nodes
            .filterNot { it.viewId?.endsWith("clips_author_username") == true } +
            id("clips_author_username", text = author, desc = author) +
            captionCandidates.map { free(it) }

    @Test
    fun `social-proof line is never captured as the caption`() {
        // Seen on a device: the caption was wrongly the social-proof line "<user> liked this reel".
        val obs = adapter.observe(snapshot(playerWith("creator.one", "viewerone liked this reel")))
        assertThat(obs?.caption).isNull() // social-proof rejected → no caption from it
    }

    @Test
    fun `the real caption wins over a competing social-proof line`() {
        val obs =
            adapter.observe(
                snapshot(
                    playerWith(
                        "sample.academy",
                        "viewer_.alt liked this reel",
                        "Build your first app this weekend with our free online class",
                    ),
                ),
            )
        assertThat(obs?.caption).isEqualTo("Build your first app this weekend with our free online class")
    }

    @Test
    fun `UI controls and ad-debug strings are never captions`() {
        listOf("See more", "Create a reel", "Test ClipsSingleImageAdsComponent", "Slide down to lock 2x speed")
            .forEach { chrome ->
                val obs = adapter.observe(snapshot(playerWith("sample.brand", chrome)))
                assertThat(obs?.caption).isNull() // chrome rejected → no caption from it
            }
    }

    @Test
    fun `a liked-by line is never stored as the creator`() {
        // Seen on a device: the username node was wrongly "sample_fan8 and 4 others" (a liked-by line). The
        // player still carries the clean "Reel by sample.creator" desc, so the adapter must reject the
        // polluted username and fall back to the clean author — never store the liked-by line verbatim.
        val obs =
            adapter.observe(
                snapshot(
                    playerWith(
                        "sample_fan8 and 4 others",
                        "spent the weekend at the lake and cannot wait to go back again soon",
                    ),
                ),
            )
        // Whatever the creator resolves to, it is NOT the polluted liked-by line.
        assertThat(obs?.creatorHandle ?: "").doesNotContain("and 4 others")
        assertThat(obs?.caption).isEqualTo("spent the weekend at the lake and cannot wait to go back again soon")
    }

    @Test
    fun `notes and follow-suggestion chrome is never a caption`() {
        // Seen on a device: "<user> shared a note:" and "Followed by <user>"
        // were wrongly stored as captions. Both are relational chrome, not the reel's caption.
        listOf("sample1604__ shared a note:", "Followed by sample.friend", "Suggested for you")
            .forEach { chrome ->
                val obs = adapter.observe(snapshot(playerWith("samplepage", chrome)))
                assertThat(obs?.caption).isNull()
            }
    }

    @Test
    fun `social-verb lines and Repost are never captions (generalised)`() {
        // Seen on a device: "<user> commented:" and "Repost" leaked as captions. The rule
        // generalises across social verbs so we don't chase each one individually.
        listOf(
            "_sample.user commented:",
            "someone replied to your comment",
            "sample.dev started following alice",
            "Repost",
        ).forEach { chrome ->
            val obs = adapter.observe(snapshot(playerWith("samplecreator", chrome)))
            assertThat(obs?.caption).isNull()
        }
    }

    @Test
    fun `a real caption containing the word liked is still kept`() {
        // Guard against over-matching: a genuine caption that merely uses "liked" is NOT social proof.
        val obs =
            adapter.observe(
                snapshot(playerWith("chef.sample", "You'll have never liked tofu this much before, trust me")),
            )
        assertThat(obs?.caption).isEqualTo("You'll have never liked tofu this much before, trust me")
    }

    @Test
    fun `a genuine single-handle creator still resolves`() {
        val obs =
            adapter.observe(
                snapshot(
                    playerWith("cafe_sample", "Dinner done right at the corner cafe with the whole family"),
                ),
            )
        assertThat(obs?.creatorHandle).isEqualTo("cafe_sample")
    }
}
