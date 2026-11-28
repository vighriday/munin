package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import app.munin.core.database.entity.WatchSpanEntity

/**
 * Watch spans that never became a Memory Object. Retention deletes through memories, so without this
 * these rows would outlive the user's retention window, and an older build may have saved an excluded
 * reel's caption in one of them.
 */
@Dao
interface UnlinkedSpanDao {
    @Query(
        "SELECT id FROM watch_span WHERE memory_id IS NULL AND exit_at < :cutoffMs " +
            "ORDER BY exit_at ASC LIMIT :limit",
    )
    suspend fun idsBefore(
        cutoffMs: Long,
        limit: Int,
    ): List<String>

    @Query("SELECT DISTINCT session_id FROM watch_span WHERE id IN (:ids)")
    suspend fun sessionIdsOf(ids: List<String>): List<String>

    @Query("DELETE FROM ingestion_job WHERE watch_span_id IN (:ids)")
    suspend fun deleteJobs(ids: List<String>)

    @Query("DELETE FROM watch_span WHERE id IN (:ids)")
    suspend fun deleteSpans(ids: List<String>)

    @Query(
        """
        DELETE FROM capture_event
        WHERE session_id IN (:sessionIds)
          AND NOT EXISTS (SELECT 1 FROM watch_span w WHERE w.session_id = capture_event.session_id)
          AND NOT EXISTS (SELECT 1 FROM memory_object m WHERE m.session_id = capture_event.session_id)
        """,
    )
    suspend fun deleteCaptureEventsOfEmptySessions(sessionIds: List<String>)

    @Query(
        """
        DELETE FROM capture_session
        WHERE id IN (:sessionIds)
          AND NOT EXISTS (SELECT 1 FROM watch_span w WHERE w.session_id = capture_session.id)
          AND NOT EXISTS (SELECT 1 FROM memory_object m WHERE m.session_id = capture_session.id)
        """,
    )
    suspend fun deleteEmptySessions(sessionIds: List<String>)

    /** Deletes unlinked spans that ended before [cutoffMs]. Bounded by [limit]; returns how many went. */
    @Transaction
    suspend fun deleteBefore(
        cutoffMs: Long,
        limit: Int,
    ): Int {
        val ids = idsBefore(cutoffMs, limit)
        if (ids.isEmpty()) return 0
        val sessions = sessionIdsOf(ids)
        deleteJobs(ids)
        deleteSpans(ids)
        deleteCaptureEventsOfEmptySessions(sessions)
        deleteEmptySessions(sessions)
        return ids.size
    }

    @Query("SELECT id FROM watch_span WHERE memory_id IS NULL AND source_app = :sourceApp")
    suspend fun idsFromSource(sourceApp: String): List<String>

    /**
     * Deletes every unlinked span whose source app is [sourceApp] (an enum name), with its job and, once
     * empty, its session. Returns how many went.
     */
    @Transaction
    suspend fun deleteFromSource(sourceApp: String): Int {
        val ids = idsFromSource(sourceApp)
        if (ids.isEmpty()) return 0
        val sessions = sessionIdsOf(ids)
        deleteJobs(ids)
        deleteSpans(ids)
        deleteCaptureEventsOfEmptySessions(sessions)
        deleteEmptySessions(sessions)
        return ids.size
    }

    /** Unlinked spans that still hold a caption, in id order so a pass can resume after [afterId]. */
    @Query(
        "SELECT * FROM watch_span WHERE memory_id IS NULL AND caption_text IS NOT NULL AND id > :afterId " +
            "ORDER BY id ASC LIMIT :limit",
    )
    suspend fun withCaptionAfter(
        afterId: String,
        limit: Int,
    ): List<WatchSpanEntity>

    @Query("UPDATE watch_span SET content_hash = NULL, creator_handle = NULL, caption_text = NULL WHERE id = :id")
    suspend fun clearContent(id: String)

    @Query("DELETE FROM ingestion_job WHERE watch_span_id = :spanId")
    suspend fun deleteJobsFor(spanId: String)

    /** Removes a span's content and its queued job. The record that a reel was watched stays. */
    @Transaction
    suspend fun scrub(id: String) {
        clearContent(id)
        deleteJobsFor(id)
    }
}
