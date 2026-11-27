package app.munin.vault

import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpanId
import kotlinx.coroutines.flow.Flow

/**
 * What the vault holds from one source app. Settings counts the sample reels through it, and loading
 * them skips the ones already stored.
 */
interface SourceAppContents {
    /** Live count of the memories from [app]. */
    fun observeMemoryCount(app: SourceApp): Flow<Int>

    /** The ids of every watch span from [app], whether or not it became a memory. */
    suspend fun watchSpanIds(app: SourceApp): Set<WatchSpanId>
}
