package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.TopicCountRow
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MemoryObjectEntity)

    // --- Full-text search leg (Recall's lexical leg). The FTS index is kept in sync with
    // memory_object on every save; searchFts runs an FTS4 MATCH and returns ids best-match first. ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFts(entity: MemoryFtsEntity)

    /**
     * Upsert a Memory Object AND its FTS row atomically so the lexical index never drifts from the
     * source table.
     *
     * The FTS row is keyed authoritatively on memory_id: we DELETE any existing FTS row for this
     * memory, then INSERT the fresh one. This replaces the old scheme that REPLACEd on a rowid derived
     * from the memory id's hash — a 31-bit fold whose ~50% birthday-collision at ~54k
     * memories silently EVICTED a colliding memory's FTS row, dropping it from lexical Recall forever.
     * Deleting by memory_id makes the operation collision-proof regardless of the rowid value.
     */
    @Transaction
    suspend fun upsertWithFts(
        entity: MemoryObjectEntity,
        fts: MemoryFtsEntity,
    ) {
        upsert(entity)
        deleteFts(fts.memoryId)
        insertFts(fts)
    }

    /** Links a span to the memory it produced (used inside the atomic save below). */
    @Query("UPDATE watch_span SET memory_id = :memoryId WHERE id = :spanId")
    suspend fun linkSpanToMemory(
        spanId: String,
        memoryId: String,
    )

    /**
     * Atomically persist a Memory Object, its FTS row, AND the span→memory back-link in ONE
     * transaction. Before this the sink wrote memory, then span-link, then embedding as
     * three separate best-effort calls, so a partial failure could orphan state. The embedding is
     * intentionally NOT in here: it may require on-device inference, is written post-commit, and is
     * rebuildable from the source row — holding a DB transaction across inference would be wrong.
     */
    @Transaction
    suspend fun saveMemoryWithLink(
        entity: MemoryObjectEntity,
        fts: MemoryFtsEntity,
        spanId: String,
    ) {
        upsert(entity)
        // Delete-then-insert keyed on memory_id — collision-proof; see upsertWithFts.
        deleteFts(fts.memoryId)
        insertFts(fts)
        linkSpanToMemory(spanId, entity.id)
        linkIngestionJobToMemory(spanId, entity.id)
    }

    /** Records which memory a span's ingestion job belongs to, so deleting the memory finds the job. */
    @Query("UPDATE ingestion_job SET memory_id = :memoryId WHERE watch_span_id = :spanId")
    suspend fun linkIngestionJobToMemory(
        spanId: String,
        memoryId: String,
    )

    /**
     * Lexical FTS4 MATCH over the indexed text columns, most matches first. Returns memory ids only;
     * the caller hydrates. FTS4 has no `bm25`, so rows are ordered by how many matching term
     * occurrences `offsets()` reports: four numbers per occurrence, so the count is its spaces.
     * Ordering before the LIMIT matters. Unordered, a common word returned whichever matches the
     * index happened to hold first, and Recall's fusion ranks by position in this list. Ties come
     * back in no particular order; the fusion's other rankings break them.
     */
    @Query(
        "SELECT memory_id FROM memory_object_fts WHERE memory_object_fts MATCH :query " +
            "ORDER BY length(offsets(memory_object_fts)) - " +
            "length(replace(offsets(memory_object_fts), ' ', '')) DESC LIMIT :limit",
    )
    suspend fun searchFts(
        query: String,
        limit: Int,
    ): List<String>

    @Query("SELECT * FROM memory_object WHERE id = :id")
    suspend fun getById(id: String): MemoryObjectEntity?

    /** Dedup lookup: the canonical Memory Object for a piece of content, if any. */
    @Query("SELECT * FROM memory_object WHERE content_fingerprint = :fingerprint LIMIT 1")
    suspend fun findByFingerprint(fingerprint: String): MemoryObjectEntity?

    /** Rewatch bump: increment watch_count and refresh updated_at for an existing canonical row. */
    @Query("UPDATE memory_object SET watch_count = watch_count + 1, updated_at = :updatedAt WHERE id = :id")
    suspend fun incrementWatchCount(
        id: String,
        updatedAt: Long,
    )

    // NOTE: a bare observeAll() with no LIMIT was removed — it materialized every row
    // (all text columns) into one List per emission, a latent OOM/ANR on a large corpus on a budget
    // device. Use observeRecent(limit) for the UI, or a cursor-paged path for any full export.

    @Query("SELECT * FROM memory_object ORDER BY captured_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<MemoryObjectEntity>>

    // The recent stream for user-facing summary surfaces (Home briefing) — sensitivity-gated so a
    // HEALTH/FINANCIAL/SEXUAL/MINOR reel's summary never renders outside the God View.
    // Same `NOT IN` gate as the Creator/Topic aggregation pages. `observeRecent` above stays
    // ungated for the God View "Consumed" surface, which honestly shows everything captured on-device.
    @Query(
        "SELECT * FROM memory_object " +
            "WHERE sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY captured_at DESC LIMIT :limit",
    )
    fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObjectEntity>>

    @Query("SELECT COUNT(*) FROM memory_object")
    fun observeCount(): Flow<Int>

    /**
     * A stable page of every stored memory, for backup export. Ordered by `id` — the
     * primary key — not by `captured_at`, because paging must be over a UNIQUE, total order: two
     * memories sharing a `captured_at` have no defined relative order, so a tie straddling a page
     * boundary could repeat one row and drop another. UUIDv7 ids are time-ordered anyway, so this is
     * also chronological in practice.
     */
    @Query("SELECT * FROM memory_object ORDER BY id ASC LIMIT :limit OFFSET :offset")
    suspend fun pageForBackup(
        limit: Int,
        offset: Int,
    ): List<MemoryObjectEntity>

    /** Total memories to back up — drives export progress and the restore summary. */
    @Query("SELECT COUNT(*) FROM memory_object")
    suspend fun countAll(): Int

    /** Memories captured in [fromMs, toMs) — inclusive start, exclusive end (today/weekly counts). */
    @Query("SELECT COUNT(*) FROM memory_object WHERE captured_at >= :fromMs AND captured_at < :toMs")
    suspend fun countCapturedBetween(
        fromMs: Long,
        toMs: Long,
    ): Int

    // --- Knowledge surfaces: query-by-creator / query-by-topic ---

    // Aggregation pages exclude SENSITIVE/EXCLUDED-category memories (HEALTH/FINANCIAL/SEXUAL/MINOR) —
    // defense-in-depth so a sensitive reel never surfaces on a Creator/Topic page
    // — and are LIMIT-bounded so a hot creator/topic can't materialize an unbounded result
    // set into RAM (the OOM footgun that removed observeAll()). Counts use countBy* below.
    @Query(
        "SELECT * FROM memory_object WHERE creator_handle = :handle " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY captured_at DESC LIMIT :limit",
    )
    fun observeByCreatorHandle(
        handle: String,
        limit: Int,
    ): Flow<List<MemoryObjectEntity>>

    @Query(
        "SELECT COUNT(*) FROM memory_object WHERE creator_handle = :handle " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR')",
    )
    suspend fun countByCreatorHandle(handle: String): Int

    @Query(
        "SELECT * FROM memory_object WHERE topic = :topic " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY captured_at DESC LIMIT :limit",
    )
    fun observeByTopic(
        topic: String,
        limit: Int,
    ): Flow<List<MemoryObjectEntity>>

    @Query(
        "SELECT COUNT(*) FROM memory_object WHERE topic = :topic " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR')",
    )
    suspend fun countByTopic(topic: String): Int

    @Query(
        "SELECT DISTINCT creator_handle FROM memory_object WHERE creator_handle IS NOT NULL " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY creator_handle LIMIT :limit",
    )
    suspend fun distinctCreators(limit: Int): List<String>

    /**
     * How many of the memories [ids] carry each stored topic, most first. Sensitivity-gated like the
     * other knowledge reads, so a gated memory's topic never reaches a summary surface.
     */
    @Query(
        "SELECT topic, COUNT(*) AS memories FROM memory_object WHERE id IN (:ids) " +
            "AND topic IS NOT NULL AND topic != '' " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "GROUP BY topic ORDER BY memories DESC, topic LIMIT :limit",
    )
    suspend fun topicCountsFor(
        ids: List<String>,
        limit: Int,
    ): List<TopicCountRow>

    @Query(
        "SELECT DISTINCT topic FROM memory_object WHERE topic IS NOT NULL " +
            "AND sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY topic LIMIT :limit",
    )
    suspend fun distinctTopics(limit: Int): List<String>

    @Query("DELETE FROM memory_object WHERE id = :id")
    suspend fun deleteById(id: String)

    // --- Retention / cascade delete ---
    // Removes a Memory Object and every dependent row in ONE transaction so there are zero
    // orphans across the object, its watch spans, its capture events, the FTS index, and the
    // vector index. Each child delete is a plain statement; @Transaction makes them atomic.

    @Query("DELETE FROM watch_span WHERE memory_id = :id")
    suspend fun deleteWatchSpans(id: String)

    /**
     * Remove the capture events for the deleted memory's session — but ONLY when no OTHER memory in
     * that session still exists. A scroll session groups many reels under one
     * session_id; the previous unconditional `session_id IN (…)` delete wiped every capture_event for
     * the whole session when a single reel was deleted, stripping the raw provenance from still-live
     * sibling memories and breaking their audit trail + the God-View session drill-down. The
     * `NOT EXISTS` guard scopes the cleanup to a session whose last memory is going away. (This runs
     * BEFORE deleteById in the transaction, so the row being deleted must be excluded via id != :id.)
     */
    @Query(
        """
        DELETE FROM capture_event
        WHERE session_id = (SELECT session_id FROM memory_object WHERE id = :id)
          AND NOT EXISTS (
            SELECT 1 FROM memory_object m
            WHERE m.session_id = capture_event.session_id AND m.id != :id
          )
        """,
    )
    suspend fun deleteCaptureEventsForMemorySession(id: String)

    @Query("DELETE FROM memory_object_fts WHERE memory_id = :id")
    suspend fun deleteFts(id: String)

    @Query("DELETE FROM memory_embedding WHERE memory_id = :id")
    suspend fun deleteEmbedding(id: String)

    @Query("DELETE FROM vector_embedding WHERE memory_object_id = :id")
    suspend fun deleteVectorEmbeddings(id: String)

    @Query("DELETE FROM media_signal WHERE memory_object_id = :id")
    suspend fun deleteMediaSignals(id: String)

    @Query("DELETE FROM card_field WHERE memory_object_id = :id")
    suspend fun deleteCardFields(id: String)

    @Query("DELETE FROM revisit_state WHERE memory_object_id = :id")
    suspend fun deleteRevisitState(id: String)

    @Query("DELETE FROM field_redaction WHERE memory_object_id = :id")
    suspend fun deleteFieldRedactions(id: String)

    /**
     * A job is keyed by the span it enriches and only learns its memory once that memory is saved, so
     * delete by either link. Runs before [deleteWatchSpans], while the memory's spans still exist.
     */
    @Query(
        "DELETE FROM ingestion_job WHERE memory_id = :id " +
            "OR watch_span_id IN (SELECT id FROM watch_span WHERE memory_id = :id)",
    )
    suspend fun deleteIngestionJobs(id: String)

    /**
     * Remove the capture session row once nothing refers to it: no other memory and no remaining watch
     * span. Runs after [deleteWatchSpans] (so this memory's own spans are gone) and before
     * [deleteById] (so the memory's session id can still be read).
     */
    @Query(
        """
        DELETE FROM capture_session
        WHERE id = (SELECT session_id FROM memory_object WHERE id = :id)
          AND NOT EXISTS (
            SELECT 1 FROM memory_object m
            WHERE m.session_id = capture_session.id AND m.id != :id
          )
          AND NOT EXISTS (SELECT 1 FROM watch_span w WHERE w.session_id = capture_session.id)
        """,
    )
    suspend fun deleteCaptureSessionIfEmpty(id: String)

    /** Every edge that touches a graph node. A memory's node id is the memory id itself. */
    @Query("DELETE FROM graph_edge WHERE from_node_id = :nodeId OR to_node_id = :nodeId")
    suspend fun deleteGraphEdgesForNode(nodeId: String)

    @Query("DELETE FROM graph_node WHERE id = :nodeId")
    suspend fun deleteGraphNode(nodeId: String)

    /**
     * Creator, topic, session and entity nodes that no edge reaches any more. Their labels are handles
     * and topics taken from deleted memories, so they must not outlive them.
     */
    @Query(
        """
        DELETE FROM graph_node
        WHERE kind != 'MEMORY'
          AND id NOT IN (SELECT from_node_id FROM graph_edge)
          AND id NOT IN (SELECT to_node_id FROM graph_edge)
        """,
    )
    suspend fun deleteOrphanGraphNodes()

    /**
     * Clears what a deleted memory sent to the cloud from the AI ledger. The row stays, because it is
     * the record that something was sent. The words and their fingerprint go with the memory.
     */
    @Query(
        "UPDATE ai_event SET payload = NULL, payload_sha256 = NULL, memory_object_id = NULL " +
            "WHERE memory_object_id = :id",
    )
    suspend fun scrubAiEvents(id: String)

    /**
     * Transactionally delete the Memory Object and all dependents — the retention engine's
     * single entry point. Zero orphans guaranteed by @Transaction atomicity.
     */
    @Transaction
    suspend fun deleteWithDependents(id: String) {
        deleteIngestionJobs(id) // first: it finds jobs through the memory's spans
        deleteWatchSpans(id)
        deleteFts(id)
        deleteEmbedding(id)
        deleteVectorEmbeddings(id) // multi-space vector table — zero orphans
        deleteMediaSignals(id) // derived content signals — zero orphans
        deleteCardFields(id) // persisted typed-card fields — zero orphans
        deleteRevisitState(id) // revisit-queue override — zero orphans
        deleteFieldRedactions(id) // per-field rejections — zero orphans
        scrubAiEvents(id) // what it sent to the cloud — the row stays, the words go
        deleteCaptureEventsForMemorySession(id)
        deleteCaptureSessionIfEmpty(id) // after the spans are gone, before the memory row
        deleteGraphEdgesForNode(id)
        deleteGraphNode(id)
        deleteById(id)
        deleteOrphanGraphNodes() // creator/topic/session nodes only this memory reached
    }

    // --- Retention policy ---

    /** Ids of memories captured before [cutoffMs]. Bounded per pass so one run cannot stall for ever. */
    @Query("SELECT id FROM memory_object WHERE captured_at < :cutoffMs ORDER BY captured_at ASC LIMIT :limit")
    suspend fun idsCapturedBefore(
        cutoffMs: Long,
        limit: Int,
    ): List<String>

    /**
     * Delete every memory captured before [cutoffMs], with its dependents. Returns how many went.
     *
     * Deliberately a loop over [deleteWithDependents] rather than whole-table statements like
     * [eraseEverything] uses. Erasing everything can take the shortcut because nothing is left to be
     * consistent with; a retention sweep leaves most of the vault in place, so each removal has to
     * take the same audited, transactional path a user-initiated delete takes — including the
     * capture-event guard that only clears a session's raw events once its LAST memory is gone.
     * A whole-table `DELETE ... WHERE captured_at <` would strip capture events out from under
     * still-live sibling memories.
     */
    @Transaction
    suspend fun deleteCapturedBefore(
        cutoffMs: Long,
        limit: Int,
    ): Int {
        val ids = idsCapturedBefore(cutoffMs, limit)
        ids.forEach { deleteWithDependents(it) }
        return ids.size
    }

    // --- One source app's memories (the sample reels) ---

    /** Ids of every memory whose source app is [sourceApp] (an enum name). */
    @Query("SELECT id FROM memory_object WHERE source_app = :sourceApp")
    suspend fun idsFromSource(sourceApp: String): List<String>

    /** Live count of the memories whose source app is [sourceApp]. */
    @Query("SELECT COUNT(*) FROM memory_object WHERE source_app = :sourceApp")
    fun observeCountFromSource(sourceApp: String): Flow<Int>

    /**
     * Delete every memory from [sourceApp], each through [deleteWithDependents]: the cascade a user's own
     * delete takes, so no dependent row is left behind. Returns how many went.
     */
    @Transaction
    suspend fun deleteFromSource(sourceApp: String): Int {
        val ids = idsFromSource(sourceApp)
        ids.forEach { deleteWithDependents(it) }
        return ids.size
    }

    // --- Erase everything ---
    // The user's right to walk away with nothing left behind. Deliberately whole-table statements
    // rather than a loop over `deleteWithDependents`: a per-row loop over a large corpus is slow,
    // and — more importantly — an interruption partway through would leave a half-erased vault
    // that still holds memories the user believes are gone.

    @Query("DELETE FROM watch_span")
    suspend fun deleteAllWatchSpans()

    @Query("DELETE FROM capture_event")
    suspend fun deleteAllCaptureEvents()

    @Query("DELETE FROM memory_object_fts")
    suspend fun deleteAllFts()

    @Query("DELETE FROM memory_embedding")
    suspend fun deleteAllEmbeddings()

    @Query("DELETE FROM vector_embedding")
    suspend fun deleteAllVectorEmbeddings()

    @Query("DELETE FROM media_signal")
    suspend fun deleteAllMediaSignals()

    @Query("DELETE FROM card_field")
    suspend fun deleteAllCardFields()

    @Query("DELETE FROM revisit_state")
    suspend fun deleteAllRevisitState()

    @Query("DELETE FROM field_redaction")
    suspend fun deleteAllFieldRedactions()

    @Query("DELETE FROM ai_event")
    suspend fun deleteAllAiEvents()

    @Query("DELETE FROM ingestion_job")
    suspend fun deleteAllIngestionJobs()

    @Query("DELETE FROM memory_object")
    suspend fun deleteAllMemories()

    @Query("DELETE FROM capture_session")
    suspend fun deleteAllCaptureSessions()

    @Query("DELETE FROM graph_edge")
    suspend fun deleteAllGraphEdges()

    @Query("DELETE FROM graph_node")
    suspend fun deleteAllGraphNodes()

    /**
     * Erase every Memory Object and everything derived from it, atomically.
     *
     * Same table set as [deleteWithDependents], in the same order, so the two cannot drift apart:
     * if a new dependent table is added to one and forgotten in the other, the forgotten rows
     * outlive the erase. Returns how many memories were removed, so the caller can tell the user a
     * number rather than a shrug.
     */
    @Transaction
    suspend fun eraseEverything(): Int {
        val removed = countAll()
        deleteAllWatchSpans()
        deleteAllIngestionJobs()
        deleteAllFts()
        deleteAllEmbeddings()
        deleteAllVectorEmbeddings()
        deleteAllMediaSignals()
        deleteAllCardFields()
        deleteAllRevisitState()
        deleteAllFieldRedactions()
        deleteAllAiEvents()
        deleteAllCaptureEvents()
        deleteAllCaptureSessions()
        deleteAllGraphEdges()
        deleteAllGraphNodes()
        deleteAllMemories()
        return removed
    }
}
