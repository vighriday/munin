package app.munin.extractor.sample

import app.munin.core.model.InteractionKind
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.segmenter.AttentionScorer
import app.munin.vault.CaptureSession
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

/** One day's sample reels: the session they were watched in, and their watch spans, oldest first. */
internal data class SampleSitting(
    val session: CaptureSession,
    val spans: List<WatchSpan>,
)

/**
 * Turns the sample file into the watch spans capture would have closed, grouped into one session per
 * day. Ids come from the file, so the same reel always becomes the same span and the same memory.
 */
internal class SampleSittings(
    private val scorer: AttentionScorer,
    private val zone: ZoneId,
) {
    fun build(
        file: SampleMemoryFile,
        now: Instant,
        packageName: String,
    ): List<SampleSitting> {
        val watched = file.reels.map { reel -> reel to now.minusMillis((reel.hoursAgo * HOUR_MS).roundToLong()) }
        return watched
            .groupBy { (_, enterAt) -> enterAt.atZone(zone).toLocalDate() }
            .toSortedMap()
            .map { (day, reels) ->
                val sessionId = SessionId("$SESSION_PREFIX$day")
                val spans =
                    reels
                        .sortedBy { (_, enterAt) -> enterAt }
                        .map { (reel, enterAt) -> span(reel, enterAt, sessionId) }
                SampleSitting(
                    session =
                        CaptureSession(
                            id = sessionId,
                            sourceApp = SourceApp.SAMPLE,
                            packageName = packageName,
                            startedAtMs = spans.first().enterAt.toEpochMilli(),
                            endedAtMs = spans.last().exitAt.toEpochMilli(),
                            reelCount = 0,
                        ),
                    spans = spans,
                )
            }
    }

    private fun span(
        reel: SampleReel,
        enterAt: Instant,
        sessionId: SessionId,
    ): WatchSpan {
        val dwellMs = (reel.dwellSeconds * SECOND_MS).roundToLong()
        // A rewatched reel looped once; a saved one was saved. No sensor or scroll reading exists for it.
        val loopCount = if (reel.rewatched) 1 else 0
        val interactions = if (reel.saved) setOf(InteractionKind.SAVE) else emptySet()
        return WatchSpan(
            id = WatchSpanId(reel.id),
            sessionId = sessionId,
            sourceApp = SourceApp.SAMPLE,
            enterAt = enterAt,
            exitAt = enterAt.plusMillis(dwellMs),
            dwellMs = dwellMs,
            loopCount = loopCount,
            wasReplayed = reel.rewatched,
            interacted = reel.saved,
            interactions = interactions,
            exitVelocity = 0f,
            // The file's id is the reel's fingerprint: the same sample is always the same memory.
            contentHash = reel.id,
            creatorHandle = reel.creator,
            captionText = reel.fullCaption,
            attention =
                scorer.score(
                    dwellMs = dwellMs,
                    loopCount = loopCount,
                    wasReplayed = reel.rewatched,
                    interacted = reel.saved,
                    exitVelocity = 0f,
                    deviceStillness = 0f,
                ),
        )
    }

    companion object {
        /** Every sample session's id starts with this, followed by the day it covers. */
        const val SESSION_PREFIX = "sample-day-"
        private const val HOUR_MS = 3_600_000.0
        private const val SECOND_MS = 1_000.0
    }
}
