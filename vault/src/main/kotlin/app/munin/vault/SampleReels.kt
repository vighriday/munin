package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId
import kotlinx.coroutines.flow.Flow

/**
 * The sample reels: about forty original, synthetic reels written for Munin, bundled from
 * `shared/sample-memory.json`, so every feature can be tried without capturing anything.
 *
 * Each one is loaded as a real watch span and memory whose source app is
 * [app.munin.core.model.SourceApp.SAMPLE], through the same ingestion and extraction path a captured
 * reel takes, and is stored, read and deleted like any other memory.
 */
interface SampleReels {
    /** How many sample memories the vault holds, live. */
    val count: Flow<Int>

    /** True when [memoryId] is a sample reel. */
    suspend fun isSample(memoryId: MemoryId): Boolean

    /** Adds every sample reel the vault doesn't hold yet. Loading twice adds nothing. Returns how many were added. */
    suspend fun load(): AppResult<Int>

    /** Deletes every sample memory with its dependents, through the normal delete path. Returns how many. */
    suspend fun remove(): AppResult<Int>
}
