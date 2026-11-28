package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId
import app.munin.core.model.SourceApp

/**
 * The Vault's deletion authority. A hard-delete removes a Memory
 * Object **and every dependent row** — watch spans, capture events, FTS index, vector
 * index, ingestion jobs — in one transaction, leaving zero orphans. A TTL/purge hook exists
 * but no policy is enabled yet (it stores forever unless the user deletes).
 */
interface RetentionEngine {
    /** Transactionally delete a Memory Object and all of its dependents (zero orphans). */
    suspend fun hardDelete(id: MemoryId): AppResult<Unit>

    /**
     * Delete every memory from [app], each through the same cascade as [hardDelete], and the watch
     * records from [app] that never became a memory. This is how the sample reels are removed. Returns
     * how many memories were removed.
     */
    suspend fun deleteFrom(app: SourceApp): AppResult<Int>

    /**
     * Erase EVERY Memory Object and everything derived from it — the user's route to leaving nothing
     * behind. Returns how many memories were removed.
     *
     * Atomic at the database level, and it also clears the encrypted media blobs on disk: wiping the
     * tables while leaving those would tell someone their memories are gone while the heaviest
     * artefacts of them remain in app storage. Settings and consent are NOT touched — this erases
     * content, not the user's configuration.
     */
    suspend fun eraseEverything(): AppResult<Int>

    /**
     * Delete memories captured before [cutoffEpochMillis] — the user's retention policy, if they set
     * one — and watch spans from before it that never became a memory. Returns how many rows of the
     * two kinds were removed.
     *
     * Bounded per call by [RETENTION_SWEEP_LIMIT] so a first sweep over a years-old vault cannot hold
     * a transaction open indefinitely on a budget phone; the caller runs again while a full batch
     * keeps coming back. Each removal takes the same audited cascade a user-initiated delete takes.
     */
    suspend fun purgeCapturedBefore(cutoffEpochMillis: Long): AppResult<Int>

    /**
     * Purge queue/audit hygiene rows, and AI ledger rows for work that stayed on the phone, older than
     * [olderThanEpochMillis]. Returns rows removed. No Memory Object content is touched, and ledger
     * rows for anything that left the phone are kept — this is operational cleanup only.
     */
    suspend fun purgeTransient(olderThanEpochMillis: Long): AppResult<Int>

    companion object {
        /**
         * Memories removed per retention sweep.
         *
         * A first sweep over a vault that predates the policy could otherwise be tens of thousands
         * of cascaded deletes in one transaction, on a phone, in the background. The worker simply
         * runs again while a full batch keeps coming back.
         */
        const val RETENTION_SWEEP_LIMIT = 200
    }
}
