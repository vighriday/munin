package app.munin.vault

import app.munin.core.model.MemoryId

/** A reel Munin auto-surfaced for a second look, with the honest reason it qualified (automation T2). */
data class RevisitItem(
    val memoryId: MemoryId,
    val title: String,
    val creator: String?,
    val reason: String,
    val dwellMs: Long,
)

/**
 * The auto-built Revisit queue (automation T2) — Munin acting on its OWN Vault, never another app. It
 * populates a "reels to revisit" list from real behavioral signals (replayed / interacted / lingered /
 * high-attention), sensitivity-gated. Every entry is user-reversible: [dismiss] removes it for good,
 * [markReviewed] records that it was handled. No silent action, no external footprint.
 */
interface RevisitQueue {
    suspend fun candidates(limit: Int = DEFAULT_LIMIT): List<RevisitItem>

    suspend fun dismiss(id: MemoryId)

    suspend fun markReviewed(id: MemoryId)

    companion object {
        const val DEFAULT_LIMIT = 20

        /** Attention floor that (alongside replay/interact/DEEP) marks a reel worth revisiting. */
        const val MIN_ATTENTION = 0.7f
    }
}
