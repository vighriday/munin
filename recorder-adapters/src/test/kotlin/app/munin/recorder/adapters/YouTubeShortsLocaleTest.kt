package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Locale regression suite: a non-English YouTube must actually capture. Previously the English string
 * "Go to channel " was a hard gate in BOTH the surface classifier and this adapter, so a Spanish,
 * Hindi, Arabic, or Portuguese phone produced zero Shorts — silently, with no error shown.
 */
class YouTubeShortsLocaleTest {
    private val adapter = YouTubeShortsAdapter()

    private fun playerSnapshot(
        channelDesc: String,
        caption: String = "3 ingredientes para una cena rápida esta noche",
        extra: List<NodeField> = emptyList(),
    ) = CaptureSnapshot(
        sourceApp = SourceApp.YOUTUBE_SHORTS,
        packageName = "com.google.android.youtube",
        eventType = A11yEventType.WINDOW_CONTENT,
        fields =
            listOf(
                NodeField(viewId = "com.google.android.youtube:id/reel_progress_bar"),
                NodeField(viewId = null, contentDesc = channelDesc),
                NodeField(viewId = null, text = caption),
            ) + extra,
        timestampMs = 1_723_600_000_000L,
        sessionId = SessionId("sess-1"),
    )

    @Test
    fun `Spanish Shorts player is recognized and captured`() {
        val snapshot = playerSnapshot("Ir al canal @cocinarapida")

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
        val observation = adapter.observe(snapshot)
        assertThat(observation).isNotNull()
        assertThat(observation!!.creatorHandle).isEqualTo("@cocinarapida")
        assertThat(observation.caption).isEqualTo("3 ingredientes para una cena rápida esta noche")
        assertThat(observation.boundaryKey).isNotNull()
    }

    @Test
    fun `Hindi Shorts player is recognized and captured`() {
        val snapshot = playerSnapshot("चैनल पर जाएं @chefdaily", caption = "आज रात के लिए तीन सामग्री वाला पास्ता")

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
        assertThat(adapter.observe(snapshot)?.creatorHandle).isEqualTo("@chefdaily")
    }

    @Test
    fun `Arabic Shorts player is recognized and captured`() {
        val snapshot = playerSnapshot("الانتقال إلى القناة @chefdaily")

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
        assertThat(adapter.observe(snapshot)?.creatorHandle).isEqualTo("@chefdaily")
    }

    @Test
    fun `English still works — no regression`() {
        val snapshot = playerSnapshot("Go to channel @chefdaily", caption = "3-ingredient pasta for tonight")

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
        val observation = adapter.observe(snapshot)
        assertThat(observation?.creatorHandle).isEqualTo("@chefdaily")
        assertThat(observation?.caption).isEqualTo("3-ingredient pasta for tonight")
    }

    @Test
    fun `a language nobody listed still captures via the handle`() {
        val snapshot = playerSnapshot("Gå til kanalen @chefdaily")

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
        assertThat(adapter.observe(snapshot)?.creatorHandle).isEqualTo("@chefdaily")
    }

    @Test
    fun `the localized channel chrome is never stored as the caption`() {
        val snapshot = playerSnapshot("Ir al canal @cocinarapida")
        assertThat(adapter.observe(snapshot)?.caption).doesNotContain("Ir al canal")
    }

    @Test
    fun `a Spanish comments sheet is still DENIED`() {
        // The privacy half: the English-only deny hints fail open in other languages, and that
        // only became reachable once the allow-gate stopped being English-locked. A visible text input
        // is the locale-independent proof that a compose box is open.
        val snapshot =
            playerSnapshot(
                "Ir al canal @cocinarapida",
                extra =
                    listOf(
                        NodeField(
                            viewId = null,
                            text = "Añade un comentario…",
                            className = "android.widget.EditText",
                            visibleToUser = true,
                        ),
                    ),
            )

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.DENIED_COMMENTS)
        // The adapter re-runs the same gate, so it captures nothing either.
        assertThat(adapter.observe(snapshot)).isNull()
    }

    @Test
    fun `a Hindi comments sheet is still DENIED`() {
        val snapshot =
            playerSnapshot(
                "चैनल पर जाएं @chefdaily",
                extra =
                    listOf(
                        NodeField(
                            viewId = null,
                            text = "टिप्पणी जोड़ें",
                            className = "android.widget.EditText",
                            visibleToUser = true,
                        ),
                    ),
            )

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.DENIED_COMMENTS)
        assertThat(adapter.observe(snapshot)).isNull()
    }

    @Test
    fun `the text-input deny is scoped to YouTube and does not reject Instagram reels`() {
        // Instagram's reel player can legitimately show a visible inline "Add a comment…" field. An
        // unscoped text-input deny would reject every IG reel and silently kill the one capture path
        // already proven on a real device — so the deny keys on YouTube's own resource id.
        val instagramReel =
            CaptureSnapshot(
                sourceApp = SourceApp.INSTAGRAM_REELS,
                packageName = "com.instagram.android",
                eventType = A11yEventType.WINDOW_CONTENT,
                fields =
                    listOf(
                        NodeField(viewId = "com.instagram.android:id/clips_video_container"),
                        NodeField(viewId = "com.instagram.android:id/clips_author_username", text = "@chef"),
                        NodeField(viewId = null, text = "3-ingredient pasta for tonight"),
                        // A visible inline comment field, labelled in a language the English hint list
                        // does not cover — so this isolates the STRUCTURAL deny, which is the thing
                        // under test. (An English "Add a comment" is separately caught by the
                        // pre-existing value-hint gate, for every app.)
                        NodeField(
                            viewId = null,
                            text = "Añadir un comentario",
                            className = "android.widget.EditText",
                            visibleToUser = true,
                        ),
                    ),
                timestampMs = 1L,
                sessionId = SessionId("s"),
            )

        assertThat(SurfaceClassifier.classify(instagramReel)).isEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `a non-player surface is still not captured in any language`() {
        // Precision is unchanged: without the Shorts progress bar there is no player, whatever the
        // channel text says. Two signals are still required.
        val notPlayer =
            CaptureSnapshot(
                sourceApp = SourceApp.YOUTUBE_SHORTS,
                packageName = "com.google.android.youtube",
                eventType = A11yEventType.WINDOW_CONTENT,
                fields = listOf(NodeField(viewId = null, contentDesc = "Ir al canal @cocinarapida")),
                timestampMs = 1L,
                sessionId = SessionId("s"),
            )

        assertThat(SurfaceClassifier.classify(notPlayer)).isNotEqualTo(Surface.REEL_PLAYER)
        assertThat(adapter.observe(notPlayer)).isNull()
    }
}
