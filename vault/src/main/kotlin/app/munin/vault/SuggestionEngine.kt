package app.munin.vault

import app.munin.core.common.DispatcherProvider
import app.munin.core.model.WatchSpan
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * The T1 "suggest-taps" engine — turns recorded patterns into read-only in-app suggestions.
 * It NEVER acts: it returns [Suggestion] data the UI renders as dismissible hints ("You rewatched @x
 * 3× — open their page?"). Zero contact with any other app; the a11y service is unaffected. Pure over
 * its inputs (recent spans + the revisit pile size) so it's fully JVM-testable.
 */
class SuggestionEngine
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val revisitQueue: RevisitQueue,
        private val dispatchers: DispatcherProvider,
    ) {
        suspend fun suggestions(limit: Int = DEFAULT_LIMIT): List<Suggestion> =
            withContext(dispatchers.default) {
                val spans = watchSpans.recentSnapshot()
                val out = mutableListOf<Suggestion>()

                // A creator rewatched enough to suggest opening their page.
                topRewatchedCreator(spans)?.let { (handle, count) ->
                    out +=
                        Suggestion(
                            kind = SuggestionKind.REWATCHED_CREATOR,
                            // Handles arrive with or without their @ (the sample reels keep it), so name
                            // the creator with exactly one.
                            text = "You keep coming back to @${handle.removePrefix("@")} ($count×). Open their page?",
                            actionRoute = "creator/$handle",
                        )
                }

                // A pile of reels waiting to revisit.
                val revisitCount = revisitQueue.candidates().size
                if (revisitCount >= REVISIT_PILE_MIN) {
                    out +=
                        Suggestion(
                            kind = SuggestionKind.REVISIT_PILE,
                            text = "$revisitCount reels are waiting for a second look.",
                            actionRoute = "revisit",
                        )
                }

                out.take(limit)
            }

        /** The most-rewatched creator this window, if any crosses [REWATCH_MIN]. */
        private fun topRewatchedCreator(spans: List<WatchSpan>): Pair<String, Int>? =
            spans
                .filter { !it.creatorHandle.isNullOrBlank() }
                .groupingBy { it.creatorHandle!! }
                .eachCount()
                .filter { it.value >= REWATCH_MIN }
                .maxByOrNull { it.value }
                ?.toPair()

        private companion object {
            const val DEFAULT_LIMIT = 3
            const val REWATCH_MIN = 3
            const val REVISIT_PILE_MIN = 3
        }
    }
