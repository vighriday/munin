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
 * A Topic hub: a subject clustered across many reels. [digest] is the "what you've learned" list —
 * high-confidence asserted fragments assembled from the topic's memories (honest: empty until real
 * extraction populates it). [creators] are the handles that fed this topic.
 */
data class TopicPage(
    val topic: String,
    val memoryCount: Int,
    val memories: List<MemoryObject>,
    val creators: List<String>,
    val digest: List<Asserted<String>>,
)

/**
 * An Entity page (product / place / …). Today an entity is a graph node (`NodeKind.ENTITY`) and this
 * page is the honest "memories mentioning this" view; typed structured fields per entity are a later
 * phase (they need a real entity table), so [memories] is the backbone here.
 */
data class EntityPage(
    val label: String,
    val kind: NodeKind,
    val memories: List<MemoryObject>,
)
