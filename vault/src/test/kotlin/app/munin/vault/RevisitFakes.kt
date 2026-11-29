package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.database.dao.SpanOfMemory
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import app.munin.core.database.entity.WatchSpanEntity
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.MemoryId
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.time.Instant

/** Full in-memory [WatchSpanDao] for the automation tests. */
class FakeWatchSpanDao : WatchSpanDao {
    val rows = mutableListOf<WatchSpanEntity>()

    override suspend fun spansOfRulesOnlyMemories(): List<SpanOfMemory> = emptyList()

    override suspend fun upsert(entity: WatchSpanEntity) {
        rows += entity
    }

    override suspend fun getById(id: String): WatchSpanEntity? = rows.firstOrNull { it.id == id }

    override suspend fun forSession(sessionId: String): List<WatchSpanEntity> =
        rows.filter { it.sessionId == sessionId }

    override suspend fun forMemory(memoryId: String): List<WatchSpanEntity> = rows.filter { it.memoryId == memoryId }

    override fun observeRecent(limit: Int): Flow<List<WatchSpanEntity>> = flowOf(rows.takeLast(limit))

    override suspend fun spansBetween(
        fromMs: Long,
        toMs: Long,
        limit: Int,
    ): List<WatchSpanEntity> = rows.filter { it.enterAt in fromMs until toMs }.take(limit)

    override suspend fun count(): Long = rows.size.toLong()

    override suspend fun idsFromSource(sourceApp: String): List<String> =
        rows.filter { it.sourceApp == sourceApp }.map { it.id }

    override suspend fun topByAttention(limit: Int): List<String> =
        rows.mapNotNull { it.memoryId }.distinct().take(limit)

    override suspend fun linkToMemory(
        spanId: String,
        memoryId: String,
    ) = Unit

    override suspend fun deleteForMemory(memoryId: String) {
        rows.removeAll { it.memoryId == memoryId }
    }

    override suspend fun deleteById(id: String) {
        rows.removeAll { it.id == id }
    }
}

/** Minimal builders for the automation tests. */
object RevisitFakes {
    fun span(
        id: String,
        creator: String?,
    ): WatchSpan =
        WatchSpan(
            id = WatchSpanId(id),
            sessionId = SessionId("s"),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            enterAt = Instant.EPOCH,
            exitAt = Instant.EPOCH.plusMillis(1_000),
            dwellMs = 1_000,
            loopCount = 0,
            wasReplayed = false,
            interacted = false,
            interactions = emptySet(),
            exitVelocity = 0f,
            contentHash = id,
            creatorHandle = creator,
            captionText = null,
            isAd = false,
            attention = AttentionSignals(DwellBucket.ENGAGED, false, false, 1f, 0f, 0.5f),
        )

    fun watchSpanRepo(spans: List<WatchSpan>): WatchSpanRepository =
        object : WatchSpanRepository {
            override suspend fun save(span: WatchSpan): AppResult<Unit> = AppResult.Success(Unit)

            override suspend fun getById(id: WatchSpanId): WatchSpan? = null

            override suspend fun forSession(sessionId: SessionId): List<WatchSpan> = emptyList()

            override fun observeRecent(limit: Int): Flow<List<WatchSpan>> = flowOf(spans)

            override suspend fun recentSnapshot(limit: Int): List<WatchSpan> = spans.take(limit)

            override suspend fun between(
                fromMs: Long,
                toMs: Long,
                limit: Int,
            ): List<WatchSpan> = emptyList()

            override suspend fun topByAttention(limit: Int): List<String> = emptyList()

            override suspend fun linkToMemory(
                spanId: WatchSpanId,
                memoryId: String,
            ): AppResult<Unit> =
                AppResult.Success(
                    Unit,
                )
        }

    fun emptyRevisitQueue(): RevisitQueue =
        object : RevisitQueue {
            override suspend fun candidates(limit: Int): List<RevisitItem> = emptyList()

            override suspend fun dismiss(id: MemoryId) = Unit

            override suspend fun markReviewed(id: MemoryId) = Unit
        }

    fun memoryEntity(
        id: String,
        summary: String?,
        creator: String?,
    ) = MemoryObjectEntity(
        id = id,
        contentFingerprint = null,
        watchCount = 1,
        sourceApp = "INSTAGRAM_REELS",
        capturedAt = 0L,
        observationMode = "UNKNOWN",
        sessionId = null,
        creatorId = null,
        creatorHandle = creator,
        summary = summary,
        summaryProvenance = PersistedProvenance.ABSENT,
        transcript = null,
        transcriptProvenance = PersistedProvenance.ABSENT,
        onScreenText = null,
        onScreenTextProvenance = PersistedProvenance.ABSENT,
        topic = null,
        topicProvenance = PersistedProvenance.ABSENT,
        extractionKind = "OTHER",
        sensitivityCategory = "NONE",
        mediaBlobId = null,
        mediaMime = null,
        mediaSize = null,
        mediaDurationMs = null,
        createdAt = 0L,
        updatedAt = 0L,
    )

    fun spanEntity(
        memoryId: String,
        replayed: Boolean = false,
        interacted: Boolean = false,
        dwellBucket: String = "ENGAGED",
        dwellMs: Long = 1_000,
    ) = WatchSpanEntity(
        id = "span-$memoryId",
        sessionId = "s",
        memoryId = memoryId,
        sourceApp = "INSTAGRAM_REELS",
        enterAt = 0L,
        exitAt = dwellMs,
        dwellMs = dwellMs,
        loopCount = if (replayed) 2 else 0,
        wasReplayed = replayed,
        interacted = interacted,
        interactions = "",
        exitVelocity = 0f,
        contentHash = null,
        creatorHandle = null,
        captionText = null,
        isAd = false,
        frameCount = 0,
        dwellBucket = dwellBucket,
        deviceStillness = 1f,
        attentionScore = 0.8f,
    )
}
