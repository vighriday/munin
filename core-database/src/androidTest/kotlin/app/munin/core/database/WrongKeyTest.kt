package app.munin.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.MemoryObjectEntity
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves the vault's encryption at rest is REAL: a DB
 * written under one SQLCipher passphrase cannot be opened or read under a different passphrase.
 * Converts the "encrypted by construction" claim into an executed assertion.
 *
 * Runs against an on-disk SQLCipher DB (not in-memory) because the point is the ciphered file:
 * write with key A, close, reopen with key B → the very first read must fail (SQLCipher rejects
 * the wrong key rather than returning plaintext), and a reopen with key A must succeed + read back.
 */
@RunWith(AndroidJUnit4::class)
class WrongKeyTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dbName = "wrong-key-test.db"

    private val keyA = "correct-horse-battery-staple".toByteArray()
    private val keyB = "an-entirely-different-key-000".toByteArray()

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        context.getDatabasePath(dbName).parentFile?.mkdirs()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    private fun open(key: ByteArray): MuninDatabase =
        Room.databaseBuilder(context, MuninDatabase::class.java, dbName)
            .openHelperFactory(SupportOpenHelperFactory(key))
            .build()

    // Block body (not `= runBlocking{}`): a JUnit4 @Test method must be `void`, and some toolchains
    // reject the expression-body form as non-void, failing the whole class with initializationError.
    @Test
    fun dbWrittenWithKeyA_cannotBeReadWithKeyB() {
        runBlocking {
            // Write one row under key A, then fully close so the file is flushed + released.
            open(keyA).apply {
                memoryDao().upsert(sampleMemory())
                close()
            }

            // Reopen under the WRONG key: the first actual read must throw (bad key => not decryptable).
            val wrong = open(keyB)
            try {
                wrong.memoryDao().getById("mem-1")
                fail("Expected the wrong-key read to throw — a decryptable DB under a different key is a leak")
            } catch (expected: Exception) {
                // Correct: SQLCipher refuses the wrong key. Any exception on first access is a pass.
                assertTrue("threw on wrong key", true)
            } finally {
                wrong.close()
            }

            // Sanity: the RIGHT key still opens and reads the row back — proves the data wasn't lost.
            open(keyA).apply {
                val row = memoryDao().getById("mem-1")
                assertNotNull("row readable again under correct key", row)
                close()
            }
        }
    }

    private fun sampleMemory() =
        MemoryObjectEntity(
            id = "mem-1",
            contentFingerprint = null,
            watchCount = 1,
            sourceApp = "INSTAGRAM_REELS",
            capturedAt = 1L,
            observationMode = "PASSIVE",
            sessionId = "s1",
            creatorId = null,
            creatorHandle = "x",
            summary = null,
            summaryProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            transcript = null,
            transcriptProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            onScreenText = null,
            onScreenTextProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            topic = null,
            topicProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
            extractionKind = "OTHER",
            sensitivityCategory = "NONE",
            mediaBlobId = null,
            mediaMime = null,
            mediaSize = null,
            mediaDurationMs = null,
            createdAt = 1L,
            updatedAt = 1L,
        )
}
