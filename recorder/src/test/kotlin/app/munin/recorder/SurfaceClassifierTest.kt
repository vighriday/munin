package app.munin.recorder

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Fail-closed-by-construction surface gate.
 *
 * The earlier fixtures are **SYNTHETIC** — constructed from the 2026-07-07 leak report and Instagram's
 * publicly-known widget naming. The fixtures under "REAL on-device regressions" encode the PROVEN
 * visible view-id sets read from the redacted diagnostic dumps (Instagram, on a real phone) — these
 * are the id-shapes actually observed on the device, not fabricated.
 *
 * The contract under test: the classifier denies FIRST on any chat/comment/story marker, and only
 * returns REEL_PLAYER on a clean full-screen player with NO deny-markers. A shared-reel-in-DM (which
 * carries BOTH clips_* AND chat markers) must resolve to DENIED_CHAT — the leak, closed by construction.
 */
class SurfaceClassifierTest {
    private val pkg = "com.instagram.android"

    private fun snap(fields: List<NodeField>) =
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

    private fun free(value: String) = NodeField(viewId = null, text = value, contentDesc = null)

    // --- The clean, capturable case ---

    /** A full-screen Reels player: clips_* present, the "Reel by" boundary desc, NO chat markers. */
    private fun reelPlayerFields() =
        listOf(
            id("clips_author_username", text = "sample.creator", desc = "sample.creator"),
            free("SAMPLE 2.0 MAX FREE this changes everything for builders"),
            id("like_count", text = "Like number is535. View likes"),
            id("comment_count", text = "Comment number is808. View comments"),
            id("clips_media_component", desc = "Reel by sample.creator. Double tap to play or pause."),
            id("clips_video_container"),
        )

    @Test
    fun `a clean full-screen reel player is REEL_PLAYER`() {
        assertThat(SurfaceClassifier.classify(snap(reelPlayerFields()))).isEqualTo(Surface.REEL_PLAYER)
    }

    // --- THE LEAK: a shared reel inside a DM thread must be DENIED ---

    @Test
    fun `a shared reel inside a DM thread is DENIED_CHAT (the friendone leak)`() {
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
        assertThat(SurfaceClassifier.classify(snap(dmWithSharedReel))).isEqualTo(Surface.DENIED_CHAT)
    }

    @Test
    fun `a DM inbox list (name colon preview rows) is DENIED_CHAT even with no clips ids`() {
        val inbox =
            listOf(
                id("row_inbox_container"),
                free("friendone: sent a reel · 5m"),
                free("mom: call me when free · 2h"),
                free("Active now"),
            )
        assertThat(SurfaceClassifier.classify(snap(inbox))).isEqualTo(Surface.DENIED_CHAT)
    }

    // --- Comment sheet over a reel ---

    @Test
    fun `a comment sheet layered over a reel is DENIED_COMMENTS`() {
        val commentSheet =
            listOf(
                id("clips_author_username", text = "sample.creator"),
                id("clips_media_component", desc = "Reel by sample.creator. Double tap to play or pause."),
                id("comment_thread_container"),
                id("row_comment", text = "someone: first!! great video"),
                id("comment_composer_edit_text"),
            )
        assertThat(SurfaceClassifier.classify(snap(commentSheet))).isEqualTo(Surface.DENIED_COMMENTS)
    }

    // --- Story viewer ---

    @Test
    fun `a story viewer is DENIED_STORY`() {
        val story =
            listOf(
                id("reel_viewer_media_container"),
                NodeField(viewId = null, contentDesc = "_.storyuser._'s story, 1 of 27, Unseen."),
                id("reel_viewer_text_container", text = "swipe up"),
            )
        assertThat(SurfaceClassifier.classify(snap(story))).isEqualTo(Surface.DENIED_STORY)
    }

    // --- Home feed ---

    @Test
    fun `a home feed post is DENIED_FEED or UNKNOWN, never REEL_PLAYER`() {
        val feed =
            listOf(
                id("row_feed_photo_profile_name", text = "feedaccount"),
                free("Just some feed post text here that is long enough to look like a caption"),
                id("row_feed_like_count", text = "1,534"),
            )
        assertThat(SurfaceClassifier.classify(snap(feed))).isNotEqualTo(Surface.REEL_PLAYER)
    }

    // --- Degenerate cases default to deny ---

    @Test
    fun `an empty snapshot is UNKNOWN (deny)`() {
        assertThat(SurfaceClassifier.classify(snap(emptyList()))).isEqualTo(Surface.UNKNOWN)
    }

    @Test
    fun `a bare clips leaf with no player fingerprint is not REEL_PLAYER`() {
        val strayLeaf = listOf(id("clips_author_username", text = "someone"))
        assertThat(SurfaceClassifier.classify(snap(strayLeaf))).isNotEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `deny-marker wins even when a full player fingerprint is also present`() {
        val playerPlusChat = reelPlayerFields() + id("direct_thread_toolbar") + free("someone: hi · 3m")
        assertThat(SurfaceClassifier.classify(snap(playerPlusChat))).isNotEqualTo(Surface.REEL_PLAYER)
    }

    // --- REAL on-device regressions (Instagram diagnostic dumps) ---
    // Instagram mounts every bottom-nav tab in ONE window. These fixtures encode the PROVEN visible
    // id-sets from the redacted diagnostic dumps so the over-strict regression can never return.

    /**
     * The exact bug: a real Reels player ALSO shows the always-on-screen Direct nav icon
     * (`direct_tab`) and the reel's share-to-DM button (`direct_share_button`). Under the old bare
     * `direct_` deny-fragment this was DENIED_CHAT and NO reel was ever captured. It must be REEL_PLAYER.
     */
    @Test
    fun `a reel with the direct nav icon and share button visible is REEL_PLAYER`() {
        val reelWithNavChrome =
            reelPlayerFields() +
                id("direct_tab", desc = "Direct") +
                id("direct_share_button", desc = "Share") +
                id("feed_tab", desc = "Home") +
                id("clips_author_info_component")
        assertThat(SurfaceClassifier.classify(snap(reelWithNavChrome))).isEqualTo(Surface.REEL_PLAYER)
    }

    /** An OPEN DM thread — proven visible ids `direct_thread` + `message_composer` — is DENIED_CHAT. */
    @Test
    fun `an open DM thread (direct_thread + message_composer) is DENIED_CHAT`() {
        val openThread =
            listOf(
                id("direct_thread_recycler_view"),
                id("message_composer_edit_text"),
                free("someone typing a message here"),
            )
        assertThat(SurfaceClassifier.classify(snap(openThread))).isEqualTo(Surface.DENIED_CHAT)
    }

    /**
     * Visibility scoping: the offscreen DM inbox list still mounted in the same window (marked
     * `visibleToUser = false`) must NOT deny a reel — the harvest drops those nodes before the gate,
     * so here we assert the gate ignores invisible chat nodes and sees the visible player.
     */
    @Test
    fun `an invisible offscreen inbox list does not deny a visible reel`() {
        val reelWithInvisibleInbox =
            reelPlayerFields() +
                id("clips_author_info_component") +
                NodeField(
                    viewId = "$pkg:id/inbox_refreshable_thread_list_recyclerview",
                    text = "offscreen inbox",
                    visibleToUser = false,
                )
        // The service harvest never records invisible nodes; simulate that by filtering as harvest does.
        val visibleOnly = reelWithInvisibleInbox.filter { it.visibleToUser }
        assertThat(SurfaceClassifier.classify(snap(visibleOnly))).isEqualTo(Surface.REEL_PLAYER)
    }

    /** But if that inbox list is actually VISIBLE (user is on the DM tab), it IS DENIED_CHAT. */
    @Test
    fun `a visible inbox thread list is DENIED_CHAT`() {
        val visibleInbox =
            listOf(
                id("inbox_refreshable_thread_list_recyclerview"),
                free("a conversation preview row"),
            )
        assertThat(SurfaceClassifier.classify(snap(visibleInbox))).isEqualTo(Surface.DENIED_CHAT)
    }

    // --- YouTube Shorts: the classifier is cross-app, not IG-only (defense-in-depth, one gate) ---

    private val ytPkg = "com.google.android.youtube"

    private fun ytDesc(value: String) = NodeField(viewId = null, text = null, contentDesc = value)

    private fun ytId(
        suffix: String,
        desc: String? = null,
    ) = NodeField(viewId = "$ytPkg:id/$suffix", text = null, contentDesc = desc)

    @Test
    fun `a YouTube Shorts player is REEL_PLAYER (progress bar + go-to-channel)`() {
        val shorts =
            listOf(
                ytId("reel_progress_bar", desc = "Video progress"),
                ytDesc("Go to channel @OtherChannel"),
                ytDesc("How to fold a shirt in 3 seconds"),
            )
        assertThat(SurfaceClassifier.classify(snap(shorts))).isEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `the YouTube watch page is NOT a Shorts player (no go-to-channel proof)`() {
        // reel_progress_bar alone (or a channel link alone) must NOT satisfy the gate.
        val watchPage = listOf(ytId("reel_progress_bar", desc = "Video progress"), ytDesc("Up next"))
        assertThat(SurfaceClassifier.classify(snap(watchPage))).isEqualTo(Surface.UNKNOWN)
    }

    @Test
    fun `a YouTube comments sheet is DENIED_COMMENTS even over a Shorts player`() {
        // Deny-first: a comments sheet open on top of a Short must not be captured.
        val commentsOverShort =
            listOf(
                ytId("reel_progress_bar", desc = "Video progress"),
                ytDesc("Go to channel @OtherChannel"),
                ytDesc("Add a comment…"),
                ytDesc("Reply to @someone"),
            )
        assertThat(SurfaceClassifier.classify(snap(commentsOverShort))).isEqualTo(Surface.DENIED_COMMENTS)
    }

    @Test
    fun `the YouTube home feed is DENIED_FEED`() {
        val home = listOf(ytDesc("Search YouTube"), ytDesc("Trending"), ytDesc("Subscriptions"))
        assertThat(SurfaceClassifier.classify(snap(home))).isEqualTo(Surface.DENIED_FEED)
    }

    // ── Hook captions must NOT be misread as chat and deny the whole reel ──

    /** Build a clean reel player but replace the caption free-text with the given hook caption. */
    private fun reelWithCaption(caption: String) = reelPlayerFields().filterNot { it.viewId == null } + free(caption)

    @Test
    fun `status substrings in ordinary captions do not refuse a player`() {
        listOf(
            "Presenting an easy pasta recipe",
            "Essential tools for your kitchen",
            "A previously unseen cooking technique",
            "Follow sent_recipe for more recipes",
        ).forEach { caption ->
            assertWithMessage(caption)
                .that(SurfaceClassifier.classify(snap(reelWithCaption(caption))))
                .isEqualTo(Surface.REEL_PLAYER)
        }
    }

    @Test
    fun `standalone chat statuses still deny even with player proof`() {
        listOf("Sent", "SEEN", "Delivered!", "Typing…", "Active now", "You sent a reel").forEach { status ->
            assertWithMessage(status)
                .that(SurfaceClassifier.classify(snap(reelWithCaption(status))))
                .isEqualTo(Surface.DENIED_CHAT)
        }
    }

    @Test
    fun `common hook captions do NOT deny a real reel player`() {
        // These are the exact false-negatives the old NAME_COLON_TEXT / RELATIVE_TIME_END regexes hit:
        // a large fraction of real short-form captions, silently denied → the app captured nothing.
        listOf(
            "POV: he finally proposed after 5 years",
            "Recipe: 3-ingredient pasta you'll make weekly",
            "Day 5: leg workout that actually works",
            "Tutorial: how to edit reels like a pro",
            "watch till the end 3s",
            "link in bio expires in 2w",
            "shop now",
        ).forEach { caption ->
            assertThat(SurfaceClassifier.classify(snap(reelWithCaption(caption))))
                .isEqualTo(Surface.REEL_PLAYER)
        }
    }

    @Test
    fun `a genuine handle-prefixed message body still reads as chat`() {
        // The deny must still fire on a real "<handle>: <body>" message line (leak protection intact).
        assertThat(SurfaceClassifier.isChatShaped("friendone: see you at the gym later")).isTrue()
        assertThat(SurfaceClassifier.isChatShaped("chat_friend: sent you a reel")).isTrue()
    }

    @Test
    fun `a chat timestamp line still reads as chat but a caption ending in a duration does not`() {
        assertThat(SurfaceClassifier.isChatShaped("Sam · 5m")).isTrue() // inbox timestamp → chat
        assertThat(SurfaceClassifier.isChatShaped("get fit in just 30d")).isFalse() // caption → not chat
    }
}
