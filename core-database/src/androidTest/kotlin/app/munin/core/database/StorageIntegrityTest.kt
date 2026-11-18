package app.munin.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.CaptureEventEntity
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Storage-integrity regressions for two silent-corruption bugs found in review.
 * Both accrue invisibly in the encrypted DB, so they get executed assertions.
 *
 * In-memory framework Room (non-SQLCipher): the behaviours under test are pure DAO/SQL semantics,
 * independent of the cipher layer (cipher is proven separately in WrongKeyTest).
 */
@RunWith(AndroidJUnit4::class)
class StorageIntegrityTest {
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

    /**
     * Deleting ONE memory in a scroll session must not wipe the capture-event provenance of the
     * SIBLING memories that share the session. The old unconditional `session_id IN (…)` delete stripped
     * every sibling's raw provenance.
     */
    @Test
    fun deletingOneMemory_keepsSiblingSessionProvenance() {
        runBlocking {
            val dao = db.memoryDao()
            val events = db.captureEventDao()
            val session = "sess-shared"

            dao.upsert(memory("mem-A", session))
            dao.upsert(memory("mem-B", session)) // sibling reel in the same scroll session
            events.insert(captureEvent("ev-A", session))
            events.insert(captureEvent("ev-B", session))
            assertEquals(2, events.countForSession(session))

            // Delete only memory A. Memory B still lives in the session.
            dao.deleteWithDependents("mem-A")

            assertEquals("sibling B survives", "mem-B", dao.getById("mem-B")?.id)
            assertEquals(
                "session capture events are NOT wiped while a sibling memory remains",
                2,
                events.countForSession(session),
            )
        }
    }

    /** When the LAST memory of a session is deleted, its session events ARE cleaned up. */
    @Test
    fun deletingLastMemory_cleansUpItsSessionEvents() {
        runBlocking {
            val dao = db.memoryDao()
            val events = db.captureEventDao()
            val session = "sess-solo"

            dao.upsert(memory("mem-only", session))
            events.insert(captureEvent("ev-1", session))
            assertEquals(1, events.countForSession(session))

            dao.deleteWithDependents("mem-only")

            assertEquals("last memory gone → its session events cleaned", 0, events.countForSession(session))
        }
    }

    /**
     * Two distinct memories must BOTH remain searchable after saving both, even if their old
     * 31-bit rowid folds would have collided. Because the FTS row is now keyed on memory_id
     * (delete-by-memory_id then insert), saving B can never evict A's FTS row.
     */
    @Test
    fun savingTwoMemories_keepsBothLexicallySearchable() {
        runBlocking {
            val dao = db.memoryDao()

            val a = memory("mem-alpha", "s1").copy(summary = "unique alpha pasta recipe")
            val b = memory("mem-beta", "s1").copy(summary = "distinct beta workout routine")
            dao.upsertWithFts(a, fts(a.id, a.summary))
            dao.upsertWithFts(b, fts(b.id, b.summary))

            val alpha = dao.searchFts("pasta", 10)
            val beta = dao.searchFts("workout", 10)

            assertTrue("memory A still lexically searchable", alpha.contains("mem-alpha"))
            assertTrue("memory B still lexically searchable", beta.contains("mem-beta"))
        }
    }

    /** Re-saving the SAME memory must not create a duplicate FTS row (delete-then-insert). */
    @Test
    fun resavingSameMemory_doesNotDuplicateFtsRow() {
        runBlocking {
            val dao = db.memoryDao()
            val m = memory("mem-x", "s1").copy(summary = "coffee brewing tips")
            dao.upsertWithFts(m, fts(m.id, m.summary))
            dao.upsertWithFts(m, fts(m.id, "coffee brewing tips updated")) // rewrite

            val hits = dao.searchFts("coffee", 10)
            assertEquals("exactly one FTS row for the memory", 1, hits.count { it == "mem-x" })
        }
    }

    private fun memory(
        id: String,
        session: String,
    ) = MemoryObjectEntity(
        id = id,
        contentFingerprint = null,
        watchCount = 1,
        sourceApp = "INSTAGRAM_REELS",
        capturedAt = 1L,
        observationMode = "PASSIVE",
        sessionId = session,
        creatorId = null,
        creatorHandle = "someone",
        summary = null,
        summaryProvenance = PersistedProvenance.ABSENT,
        transcriptProvenance = PersistedProvenance.ABSENT,
        onScreenTextProvenance = PersistedProvenance.ABSENT,
        topicProvenance = PersistedProvenance.ABSENT,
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

    private fun captureEvent(
        id: String,
        session: String,
    ) = CaptureEventEntity(
        id = id,
        sourceApp = "INSTAGRAM_REELS",
        occurredAt = 1L,
        sessionId = session,
        onScreenText = null,
        captionText = null,
        creatorHandle = "someone",
        mediaBlobId = null,
    )

    // The DAO now keys the FTS row on memory_id (delete-then-insert), so this rowid only needs to be a
    // deterministic long — its exact value no longer affects correctness. Kept local so core-database's
    // test does not depend on the vault module.
    private fun fts(
        memoryId: String,
        summary: String?,
    ) = MemoryFtsEntity(
        rowId = (memoryId.hashCode().toLong() and 0x7FFF_FFFFL),
        memoryId = memoryId,
        summary = summary,
        transcript = null,
        onScreenText = null,
        topic = null,
    )
}
