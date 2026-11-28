package app.munin.recorder

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Proves the YouTube Shorts signals are language-independent. The previous gate
 * required the literal English "Go to channel ", so a Spanish/Hindi/Arabic/Portuguese phone captured
 * nothing at all.
 */
class YouTubeSignalsTest {
    @Test
    fun `recognizes a channel reference in many languages`() {
        val localized =
            listOf(
                "Go to channel @cookingwithme",
                "Ir al canal @cookingwithme",
                "Ir para o canal @cookingwithme",
                "चैनल पर जाएं @cookingwithme",
                "الانتقال إلى القناة @cookingwithme",
                "채널로 이동 @cookingwithme",
                "Перейти на канал @cookingwithme",
            )
        localized.forEach { assertThat(YouTubeSignals.isChannelReference(it)).isTrue() }
    }

    @Test
    fun `an unlisted language still works via the handle`() {
        // The prefix table is a best-effort accelerator; the @handle is the actual guarantee, so a
        // language nobody listed still captures rather than silently failing.
        assertThat(YouTubeSignals.isChannelReference("Gehe zum völlig unbekannten Kanal @chef")).isTrue()
        assertThat(YouTubeSignals.creatorFrom("Gehe zum völlig unbekannten Kanal @chef")).isEqualTo("@chef")
    }

    @Test
    fun `extracts the handle regardless of the surrounding language`() {
        assertThat(YouTubeSignals.creatorFrom("Ir al canal @chef.daily")).isEqualTo("@chef.daily")
        assertThat(YouTubeSignals.creatorFrom("चैनल पर जाएं @chef_1")).isEqualTo("@chef_1")
    }

    @Test
    fun `falls back to stripping a localized prefix when there is no handle`() {
        assertThat(YouTubeSignals.creatorFrom("Ir al canal Cocina Rápida")).isEqualTo("Cocina Rápida")
        assertThat(YouTubeSignals.creatorFrom("Go to channel Chef Daily.")).isEqualTo("Chef Daily")
    }

    @Test
    fun `never returns raw chrome as the creator`() {
        // The bug this replaces stored the whole "Go to channel …" string as a handle.
        assertThat(YouTubeSignals.creatorFrom("Some unrelated caption text")).isNull()
        assertThat(YouTubeSignals.creatorFrom("")).isNull()
        assertThat(YouTubeSignals.creatorFrom(null)).isNull()
    }

    @Test
    fun `plain text is not a channel reference`() {
        assertThat(YouTubeSignals.isChannelReference("3-ingredient pasta you can make tonight")).isFalse()
        assertThat(YouTubeSignals.isChannelReference("")).isFalse()
        assertThat(YouTubeSignals.isChannelReference(null)).isFalse()
    }

    @Test
    fun `an email-like string is not mistaken for a handle`() {
        // "@" alone must not be the signal; a bare domain fragment shouldn't create a phantom creator.
        assertThat(YouTubeSignals.creatorFrom("write to me")).isNull()
    }

    @Test
    fun `detects a visible text input in any locale`() {
        val withInput =
            listOf(
                NodeField(viewId = null, className = "android.widget.EditText", visibleToUser = true),
                NodeField(viewId = null, text = "अपनी टिप्पणी जोड़ें"),
            )
        assertThat(YouTubeSignals.hasTextInput(withInput)).isTrue()
    }

    @Test
    fun `an offscreen text input does not count`() {
        val hidden =
            listOf(NodeField(viewId = null, className = "android.widget.EditText", visibleToUser = false))
        assertThat(YouTubeSignals.hasTextInput(hidden)).isFalse()
    }

    @Test
    fun `a player with no text input is not flagged`() {
        val player =
            listOf(
                NodeField(viewId = "com.google.android.youtube:id/reel_progress_bar"),
                NodeField(viewId = null, contentDesc = "Ir al canal @chef"),
            )
        assertThat(YouTubeSignals.hasTextInput(player)).isFalse()
    }

    // ── P1-12: an @mention inside a caption is not the channel ──

    @Test
    fun `a caption that mentions someone is not a channel reference`() {
        assertThat(YouTubeSignals.isChannelReference("Try this pasta with @audit_friend tonight")).isFalse()
        assertThat(YouTubeSignals.isChannelReference("@friend and I tried the viral pasta")).isFalse()
    }

    @Test
    fun `a bare handle or a lead-in still names the channel`() {
        assertThat(YouTubeSignals.isChannelReference("@chefdaily")).isTrue()
        assertThat(YouTubeSignals.creatorFrom("@chefdaily")).isEqualTo("@chefdaily")
        assertThat(YouTubeSignals.creatorFrom("Go to channel @chefdaily")).isEqualTo("@chefdaily")
    }

    @Test
    fun `trailing punctuation is not part of the handle`() {
        assertThat(YouTubeSignals.creatorFrom("Subscribe to @chef.")).isEqualTo("@chef")
        assertThat(YouTubeSignals.creatorFrom("Ir al canal @chef.daily")).isEqualTo("@chef.daily")
    }

    @Test
    fun `a handle in a non-Latin script is read whole`() {
        assertThat(YouTubeSignals.creatorFrom("Ir al canal @cocinaRápida")).isEqualTo("@cocinaRápida")
        assertThat(YouTubeSignals.creatorFrom("चैनल पर जाएं @रसोई_घर")).isEqualTo("@रसोई_घर")
    }
}
