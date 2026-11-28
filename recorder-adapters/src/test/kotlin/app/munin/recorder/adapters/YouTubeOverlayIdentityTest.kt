package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import app.munin.recorder.ReelIdentityTracker
import app.munin.recorder.ReelObservation
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Audit P0-10 and P1-11: a sheet, menu or panel opened over a playing Short must never change its
 * caption or its identity, in any language, even when the gate lets the screen through (a resting
 * comment sheet with no text box, on a phone whose language the English hints do not cover).
 */
class YouTubeOverlayIdentityTest {
    private val adapter = YouTubeShortsAdapter()
    private val pkg = "com.google.android.youtube"
    private val session = SessionId.new()

    private fun desc(value: String) = NodeField(viewId = null, contentDesc = value)

    private fun screen(
        channel: String,
        atMs: Long,
        vararg nodes: NodeField,
    ) = CaptureSnapshot(
        sourceApp = SourceApp.YOUTUBE_SHORTS,
        packageName = pkg,
        eventType = A11yEventType.WINDOW_CONTENT,
        fields =
            listOf(NodeField(viewId = "$pkg:id/reel_progress_bar", contentDesc = "Progress"), desc(channel)) + nodes,
        timestampMs = atMs,
        sessionId = session,
    )

    private fun ReelIdentityTracker.read(snapshot: CaptureSnapshot): ReelObservation {
        val observation = requireNotNull(adapter.observe(snapshot)) { "the Short was not recognised" }
        return identify(observation, snapshot.eventType, null)
    }

    private val overlays =
        mapOf(
            "Spanish comment sheet" to
                listOf(
                    desc("Comentarios"),
                    desc("@vecina_curiosa"),
                    desc("Yo le pondría mucho más ajo y un poco de guindilla, queda espectacular"),
                ),
            "Hindi comment sheet" to
                listOf(
                    desc("टिप्पणियां"),
                    desc("@rasoi_premi"),
                    desc("मैंने कल यही बनाया और मेरे पूरे परिवार को बहुत पसंद आया, धन्यवाद"),
                ),
            "English menu" to
                listOf(
                    desc("Don't recommend this channel"),
                    desc("Dislike this video"),
                    desc("Report this video for something that is wrong with it"),
                ),
            "Description panel" to
                listOf(
                    desc("Description"),
                    desc("Full recipe with all the measurements and the story of how my grandmother taught me"),
                ),
        )

    @Test
    fun `nothing drawn over a playing Short changes its caption or identity`() {
        overlays.forEach { (name, nodes) ->
            val tracker = ReelIdentityTracker()
            val playing =
                listOf(0L, 1_000L, 2_000L, 3_000L).map { at ->
                    tracker.read(screen("Ir al canal @cocinarapida", at, desc("Pasta al ajillo en 10 minutos")))
                }.last()
            val covered =
                tracker.read(
                    screen(
                        "Ir al canal @cocinarapida",
                        4_000,
                        desc("Pasta al ajillo en 10 minutos"),
                        *nodes.toTypedArray(),
                    ),
                )

            assertWithMessage(name).that(covered.caption).isEqualTo("Pasta al ajillo en 10 minutos")
            assertWithMessage(name).that(covered.reelId).isEqualTo(playing.reelId)
            assertWithMessage(name).that(covered.boundaryKey).isEqualTo(playing.boundaryKey)
            assertWithMessage(name).that(covered.creatorHandle).isEqualTo("@cocinarapida")
        }
    }
}
