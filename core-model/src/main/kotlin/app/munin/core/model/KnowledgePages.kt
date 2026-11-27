package app.munin.core.model

/**
 * A Creator dossier: everything one creator put in front of the user, aggregated. Built from the
 * memories whose `creator_handle` matches (query-by-creator). [memoryCount] is the true total even
 * when [memories] is a capped page.
 */
data class CreatorPage(
    val handle: String,
    val displayName: String?,
    val memoryCount: Int,
    val memories: List<MemoryObject>,
    val topics: List<String>,
)

/**
 * A Topic hub: a subject clustered across many reels. [creators] are the handles that fed this topic.
 * Its "what you've learned" digest is written from [memories] by the Topic screen, not stored here.
 */
data class TopicPage(
    val topic: String,
    val memoryCount: Int,
    val memories: List<MemoryObject>,
    val creators: List<String>,
)
