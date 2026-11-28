package app.munin.recorder

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.internal.SensitiveSurfaceGuard
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The capture gate against the words real captions use. Every caption in [REALISTIC_CAPTIONS] must
 * leave a clean player capturable, and every refusal below must still refuse: the deny rules stay
 * deny-first, they just stop firing on ordinary language.
 */
class CaptionGateTableTest {
    private val ig = "com.instagram.android"
    private val yt = "com.google.android.youtube"

    private fun igPlayer(vararg extra: NodeField) =
        listOf(
            NodeField(viewId = "$ig:id/clips_author_username", text = "chef.daily"),
            NodeField(viewId = "$ig:id/clips_media_component", contentDesc = "Reel by chef.daily. Double tap to play."),
            NodeField(viewId = "$ig:id/clips_video_container"),
        ) + extra

    private fun ytPlayer(vararg extra: NodeField) =
        listOf(
            NodeField(viewId = "$yt:id/reel_progress_bar", contentDesc = "Video progress"),
            NodeField(viewId = null, contentDesc = "Go to channel @chefdaily"),
        ) + extra

    private fun free(value: String) = NodeField(viewId = null, text = value)

    private fun snap(
        app: SourceApp,
        fields: List<NodeField>,
    ) = CaptureSnapshot(
        sourceApp = app,
        packageName = if (app == SourceApp.YOUTUBE_SHORTS) yt else ig,
        eventType = A11yEventType.WINDOW_CONTENT,
        fields = fields,
        timestampMs = 1_000L,
        sessionId = SessionId.new(),
    )

    @Test
    fun `realistic captions leave an Instagram player capturable`() {
        assertThat(REALISTIC_CAPTIONS.size).isAtLeast(50)
        REALISTIC_CAPTIONS.forEach { caption ->
            val fields = igPlayer(free(caption))
            assertWithMessage(caption).that(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, fields)))
                .isEqualTo(Surface.REEL_PLAYER)
            assertWithMessage(caption).that(SensitiveSurfaceGuard.isSensitive(fields)).isFalse()
            assertWithMessage(caption).that(SurfaceClassifier.isChatShaped(caption)).isFalse()
        }
    }

    @Test
    fun `realistic captions leave a YouTube Shorts player capturable`() {
        REALISTIC_CAPTIONS.forEach { caption ->
            val fields = ytPlayer(NodeField(viewId = null, contentDesc = caption))
            assertWithMessage(caption).that(SurfaceClassifier.classify(snap(SourceApp.YOUTUBE_SHORTS, fields)))
                .isEqualTo(Surface.REEL_PLAYER)
            assertWithMessage(caption).that(SensitiveSurfaceGuard.isSensitive(fields)).isFalse()
        }
    }

    // ── Refusals that must survive ──

    @Test
    fun `chat statuses on their own still refuse`() {
        listOf("Seen", "Seen 2h ago", "Sent", "Delivered", "Typing…", "Active now", "You sent a reel", "Message…")
            .forEach { status ->
                assertWithMessage(status)
                    .that(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, igPlayer(free(status)))))
                    .isEqualTo(Surface.DENIED_CHAT)
            }
    }

    @Test
    fun `two message lines refuse the screen in any script`() {
        val english = igPlayer(free("friendone: see you at the gym later"), free("Sam: bring the keys"))
        val hindi = igPlayer(free("राहुल: कल मिलते हैं"), free("प्रिया: ठीक है, शाम को"))
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, english))).isEqualTo(Surface.DENIED_CHAT)
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, hindi))).isEqualTo(Surface.DENIED_CHAT)
    }

    @Test
    fun `one message line with a chat time still refuses`() {
        val fields = igPlayer(free("friendone: sent a reel · 5m"))
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, fields))).isEqualTo(Surface.DENIED_CHAT)
    }

    @Test
    fun `a lone name-colon caption no longer refuses the screen`() {
        listOf("Sam: see you at the gym later", "Chef John: the perfect omelette").forEach { caption ->
            assertWithMessage(caption)
                .that(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, igPlayer(free(caption)))))
                .isEqualTo(Surface.REEL_PLAYER)
        }
    }

    @Test
    fun `a username-shaped message line is still never a caption`() {
        assertThat(SurfaceClassifier.isChatShaped("friendone: see you at the gym later")).isTrue()
        assertThat(SurfaceClassifier.isChatShaped("chat_friend: sent you a reel")).isTrue()
        assertThat(SurfaceClassifier.isChatShaped("rahul_99: कल मिलते हैं")).isTrue()
    }

    @Test
    fun `the story viewer still refuses, by its own format`() {
        val viewer = igPlayer(NodeField(viewId = null, contentDesc = "_.storyuser._'s story, 1 of 27, Unseen."))
        val tray = igPlayer(NodeField(viewId = null, contentDesc = "friendone's story, unseen."))
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, viewer))).isEqualTo(Surface.DENIED_STORY)
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, tray))).isEqualTo(Surface.DENIED_STORY)
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, igPlayer(free("Your story")))))
            .isEqualTo(Surface.DENIED_STORY)
    }

    @Test
    fun `one-time codes, card codes and passwords still refuse as whole words`() {
        listOf("Enter OTP", "Your OTP is 482913", "CVV", "Password", "Enter your password", "Enter PIN")
            .forEach { value ->
                assertWithMessage(value).that(SensitiveSurfaceGuard.isSensitive(igPlayer(free(value)))).isTrue()
            }
    }

    @Test
    fun `S2 Instagram's comment box showing only its hint is not a typed text box`() {
        val hint =
            NodeField(viewId = null, text = "Add a comment…", className = "android.widget.EditText", showingHint = true)
        val typed = hint.copy(text = "my bank pin is", showingHint = false)
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(SourceApp.INSTAGRAM_REELS, igPlayer(hint)))).isFalse()
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(SourceApp.INSTAGRAM_REELS, igPlayer(typed)))).isTrue()
        // YouTube's box, and any caller that does not say which app, still refuse every text box.
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(SourceApp.YOUTUBE_SHORTS, ytPlayer(hint)))).isTrue()
        assertThat(SensitiveSurfaceGuard.isSensitive(igPlayer(hint))).isTrue()
    }

    // ── Suspicions S1, S2, S6 ──

    @Test
    fun `S1 the YouTube nav bar beside a Short does not refuse it`() {
        val fields =
            ytPlayer(
                NodeField(viewId = null, contentDesc = "Home"),
                NodeField(viewId = null, contentDesc = "Shorts"),
                NodeField(viewId = null, contentDesc = "Subscriptions"),
                NodeField(viewId = null, contentDesc = "Subscriptions: New content is available"),
                NodeField(viewId = null, contentDesc = "You"),
            )
        assertThat(SurfaceClassifier.classify(snap(SourceApp.YOUTUBE_SHORTS, fields))).isEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `S1 the YouTube home feed is still refused`() {
        val home =
            listOf(
                NodeField(viewId = null, contentDesc = "Search YouTube"),
                NodeField(viewId = null, contentDesc = "Subscriptions"),
                NodeField(viewId = null, contentDesc = "Go to channel @chefdaily"),
            )
        assertThat(SurfaceClassifier.classify(snap(SourceApp.YOUTUBE_SHORTS, home))).isEqualTo(Surface.DENIED_FEED)
    }

    @Test
    fun `S2 Instagram's resting comment field does not refuse the reel`() {
        val fields = igPlayer(free("Easy 5 minute breakfast ideas"), free("Add a comment…"))
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, fields))).isEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `S2 a YouTube comment box still refuses the Short`() {
        val fields = ytPlayer(NodeField(viewId = null, contentDesc = "Add a comment…"))
        assertThat(
            SurfaceClassifier.classify(snap(SourceApp.YOUTUBE_SHORTS, fields)),
        ).isEqualTo(Surface.DENIED_COMMENTS)
    }

    @Test
    fun `S6 Instagram story ids do not refuse a YouTube Short`() {
        val fields =
            ytPlayer(
                NodeField(viewId = "$yt:id/reel_viewer_overlay"),
                NodeField(viewId = "$yt:id/story_badge"),
            )
        assertThat(SurfaceClassifier.classify(snap(SourceApp.YOUTUBE_SHORTS, fields))).isEqualTo(Surface.REEL_PLAYER)
    }

    @Test
    fun `S6 Instagram story ids still refuse on Instagram`() {
        val fields = igPlayer(NodeField(viewId = "$ig:id/reel_viewer_media_container"))
        assertThat(SurfaceClassifier.classify(snap(SourceApp.INSTAGRAM_REELS, fields))).isEqualTo(Surface.DENIED_STORY)
    }

    companion object {
        /** Captions shaped like the ones people post. None may refuse a clean player. */
        val REALISTIC_CAPTIONS =
            listOf(
                "The best pasta I've ever seen",
                "10 essential tips for beginners",
                "A present for my mum",
                "Pizza delivered in 10 minutes",
                "Tell me your story in the comments",
                "Ingredients: 2 eggs, 1 cup flour",
                "Plot twist: it was him all along",
                "Hotpot night with friends",
                "Footprint of a dinosaur found on the beach",
                "Chicken potpie for a cold night",
                "Recipe: 3-ingredient pasta you'll make weekly",
                "POV: you finally learned to cook",
                "Day 12: learning piano from scratch",
                "How I meal prep for the whole week",
                "Morning routine that changed my life",
                "Wait for the end 😂",
                "This hack saves me 20 minutes every day",
                "Sentence structure tips for IELTS writing",
                "Prototyping a new app in one weekend",
                "My grandma's secret lasagna recipe",
                "Best street food in Delhi #foodie #delhi",
                "Unpopular opinion: pineapple belongs on pizza",
                "Fun fact: octopuses have three hearts",
                "Pro tip: salt your pasta water like the sea",
                "Step 1: preheat the oven to 200°C",
                "Method: whisk, fold, bake for 25 minutes",
                "Things I wish I knew before moving to London",
                "Rate this outfit from 1 to 10",
                "Easy 5 minute breakfast ideas",
                "Who else does this? 🙋‍♀️",
                "Ek dum asli Punjabi chole 🔥",
                "Sunday reset: clean with me",
                "Before vs after: 30 days of running",
                "Answer: the second one!",
                "Q&A: your questions about my diet",
                "Story time: how I got my first job",
                "Wait till you see the ending",
                "Our story begins in a tiny village",
                "Mom's story, finally told",
                "Ingredients:\n- 2 eggs\n- 1 cup flour",
                "Fact: honey never spoils",
                "Chef John: the perfect omelette",
                "Note to self: drink more water",
                "Life update: we moved to Goa!",
                "Price: ₹250 only at this stall",
                "Spoiler: it's delicious",
                "Level 1 vs Level 100 chef",
                "Taste test: 5 cheap vs expensive chocolates",
                "Tag someone who needs this",
                "ingredients: 2 eggs, 1 cup flour",
                "plot twist: the dog did it",
                "Rare, unseen footage of a snow leopard",
                "Seen on the streets of Mumbai today, absolutely wild",
                "आज रात के लिए तीन सामग्री वाला पास्ता",
                "सामग्री: 2 अंडे, 1 कप आटा",
                "घर पर बनाएं आसान समोसे",
                "माँ की रसोई से: दाल मखनी",
                "Receta: tortilla de patatas en 10 minutos",
                "Ingredientes: 3 huevos, 2 patatas y sal",
                "Giro inesperado: era él todo el tiempo",
                "El mejor truco para pelar ajos",
                "Cuéntame tu historia en los comentarios",
                "Paso 1: precalienta el horno",
                "receta: arroz con leche de la abuela",
            )
    }
}
