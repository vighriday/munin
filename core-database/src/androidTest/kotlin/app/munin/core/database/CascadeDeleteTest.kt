package app.munin.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.EmbeddingEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.WatchSpanEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves the retention engine's cascade delete leaves ZERO orphans — the
 * "correct by construction" claim converted into an executed assertion while the schema is small.
 *
 * The cascade is MANUAL (a single `@Transaction` in [MemoryDao.deleteWithDependents] that deletes
 * every child by `memory_id`), not FK-driven — no entity declares `@ForeignKey` yet, so
 * `PRAGMA foreign_keys = ON` currently guards nothing; this test guards the real mechanism.
 *
 * Uses a framework (non-SQLCipher) in-memory DB: the cascade is pure DDL/transaction behavior,
 * independent of the cipher layer (the cipher layer is proven separately in WrongKeyTest).
 */
@RunWith(AndroidJUnit4::class)
class CascadeDeleteTest {
    private lateinit var db: MuninDatabase

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                MuninDatabase::class.java,
            ).build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    // Block body (not `= runBlocking{}`): a JUnit4 @Test must be void; the expression-body form can
    // fail the whole class with initializationError on some toolchains (see WrongKeyTest).
    @Test
    fun deleteWithDependents_leavesZeroOrphans() {
        runBlocking {
            val memoryDao = db.memoryDao()
            val watchSpanDao = db.watchSpanDao()
            val embeddingDao = db.embeddingDao()

            val id = "mem-cascade-1"
            memoryDao.upsert(memoryObject(id))
            watchSpanDao.upsert(watchSpan(id = "span-1", memoryId = id))
            watchSpanDao.upsert(watchSpan(id = "span-2", memoryId = id))
            embeddingDao.upsert(embedding(memoryId = id))

            // Pre-conditions: the object and its children exist.
            assertNotNull("memory seeded", memoryDao.getById(id))
            assertEquals("two spans seeded", 2, watchSpanDao.forMemory(id).size)
            assertNotNull("embedding seeded", embeddingDao.getById(id))

            // The single transactional entry point.
            memoryDao.deleteWithDependents(id)

            // Zero orphans anywhere.
            assertNull("memory gone", memoryDao.getById(id))
            assertEquals("no orphan spans", 0, watchSpanDao.forMemory(id).size)
            assertNull("no orphan embedding", embeddingDao.getById(id))
            assertEquals("watch_span table empty", 0L, watchSpanDao.count())
            assertEquals("embedding table empty", 0L, embeddingDao.count())
        }
    }

    private fun memoryObject(id: String) =
        MemoryObjectEntity(
            id = id,
            contentFingerprint = null,
            watchCount = 1,
            sourceApp = "INSTAGRAM_REELS",
            capturedAt = 1L,
            observationMode = "PASSIVE",
            sessionId = "sess-1",
            creatorId = null,
            creatorHandle = "someone",
            summary = null,
            summaryProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            transcriptProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            onScreenTextProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            topicProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            transcript = null,
            onScreenText = null,
            topic = null,
            extractionKind = "OTHER",
            sensitivityCategory = "NONE",
            mediaBlobId = null,
            mediaMime = null,
            mediaSize = null,
            mediaDurationMs = null,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun watchSpan(
        id: String,
        memoryId: String,
    ) = WatchSpanEntity(
        id = id,
        sessionId = "sess-1",
        memoryId = memoryId,
        sourceApp = "INSTAGRAM_REELS",
        enterAt = 1L,
        exitAt = 2L,
        dwellMs = 1L,
        loopCount = 0,
        wasReplayed = false,
        interacted = false,
        interactions = "",
        exitVelocity = 0f,
        contentHash = null,
        creatorHandle = "someone",
        captionText = null,
        isAd = false,
        frameCount = 0,
        dwellBucket = "SHORT",
        deviceStillness = 0f,
        attentionScore = 0f,
    )

    private fun embedding(memoryId: String) =
        EmbeddingEntity(
            memoryId = memoryId,
            dims = 4,
            modelId = "test",
            vector = byteArrayOf(0, 1, 2, 3),
            updatedAt = 1L,
        )
}
