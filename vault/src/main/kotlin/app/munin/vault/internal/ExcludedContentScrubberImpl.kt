package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.UnlinkedSpanDao
import app.munin.vault.ExcludedContentScrubber
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** Walks unlinked spans in id order, a page at a time, so a large vault never loads all of them. */
internal class ExcludedContentScrubberImpl
    @Inject
    constructor(
        private val spans: UnlinkedSpanDao,
    ) : ExcludedContentScrubber {
        override suspend fun scrub(isExcluded: (String) -> Boolean): AppResult<Int> =
            try {
                var scrubbed = 0
                var cursor = ""
                do {
                    val page = spans.withCaptionAfter(cursor, PAGE_SIZE)
                    page.filter { span -> span.captionText?.let(isExcluded) == true }.forEach { span ->
                        spans.scrub(span.id)
                        scrubbed++
                    }
                    cursor = page.lastOrNull()?.id ?: cursor
                } while (page.size == PAGE_SIZE)
                scrubbed.asSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Failure(MuninError.Storage("failed to scrub excluded content", e))
            }

        private companion object {
            const val PAGE_SIZE = 200
        }
    }
