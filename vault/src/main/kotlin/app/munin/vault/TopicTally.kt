package app.munin.vault

import app.munin.core.model.MemoryId

/** A stored topic and how many of the counted memories carry it. */
data class TopicCount(
    val topic: String,
    val memories: Int,
)

/**
 * Counts the topics stored on a set of memories. Only topics extraction actually recorded are counted,
 * and a sensitivity-gated memory contributes nothing, so a summary built on this never shows a topic
 * the vault does not hold.
 */
interface TopicTally {
    /** The most common topics among [memoryIds], most first, at most [limit] of them. */
    suspend fun topicsOf(
        memoryIds: Collection<MemoryId>,
        limit: Int = DEFAULT_LIMIT,
    ): List<TopicCount>

    companion object {
        const val DEFAULT_LIMIT = 5
    }
}
