package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.IngestionJobEntity
import app.munin.core.database.entity.WatchSpanEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spans with no memory are invisible to the memory-based retention sweep, so they get their own: they
 * must leave with the user's retention window, and any excluded content in them must be scrubbed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class UnlinkedSpanDaoTest {
    private lateinit var db: MuninDatabase

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MuninDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `retention removes an old span with no memory, its job and the session it emptied`() =
        runBlocking<Unit> {
            seed("old", session = "s1", exitAt = OLD)

            val removed = db.unlinkedSpanDao().deleteBefore(CUTOFF, LIMIT)

            assertThat(removed).isEqualTo(1)
            assertThat(db.watchSpanDao().count()).isEqualTo(0)
            assertThat(db.ingestionJobDao().observeRecent(LIMIT).first()).isEmpty()
            assertThat(db.captureSessionDao().count()).isEqualTo(0)
        }

    @Test
    fun `retention keeps a recent span and a span that has a memory`() =
        runBlocking<Unit> {
            seed("recent", session = "s1", exitAt = RECENT)
            seed("linked", session = "s2", exitAt = OLD, memoryId = "mem-1")

            val removed = db.unlinkedSpanDao().deleteBefore(CUTOFF, LIMIT)

            assertThat(removed).isEqualTo(0)
            assertThat(db.watchSpanDao().count()).isEqualTo(2)
            assertThat(db.captureSessionDao().count()).isEqualTo(2)
        }

    @Test
    fun `a session that still holds another span survives the sweep`() =
        runBlocking<Unit> {
            seed("old", session = "s1", exitAt = OLD)
            seed("recent", session = "s1", exitAt = RECENT)

            db.unlinkedSpanDao().deleteBefore(CUTOFF, LIMIT)

            assertThat(db.watchSpanDao().getById("recent")).isNotNull()
            assertThat(db.captureSessionDao().count()).isEqualTo(1)
        }

    @Test
    fun `one sweep is bounded by its limit and takes the oldest first`() =
        runBlocking<Unit> {
            seed("oldest", session = "s1", exitAt = OLD)
            seed("older", session = "s1", exitAt = OLD + 1)

            val removed = db.unlinkedSpanDao().deleteBefore(CUTOFF, limit = 1)

            assertThat(removed).isEqualTo(1)
            assertThat(db.watchSpanDao().getById("oldest")).isNull()
            assertThat(db.watchSpanDao().getById("older")).isNotNull()
        }

    @Test
    fun `removing a source deletes only its unlinked spans, their jobs and the sessions they emptied`() =
        runBlocking<Unit> {
            seed("sample", session = "s1", exitAt = RECENT, source = "SAMPLE")
            seed("sample-linked", session = "s2", exitAt = RECENT, memoryId = "mem-1", source = "SAMPLE")
            seed("captured", session = "s3", exitAt = OLD)

            val removed = db.unlinkedSpanDao().deleteFromSource("SAMPLE")

            assertThat(removed).isEqualTo(1)
            assertThat(db.watchSpanDao().getById("sample")).isNull()
            assertThat(db.captureSessionDao().getById("s1")).isNull()
            assertThat(db.ingestionJobDao().getById("job-sample")).isNull()
            assertThat(db.watchSpanDao().getById("sample-linked")).isNotNull()
            assertThat(db.watchSpanDao().getById("captured")).isNotNull()
        }

    @Test
    fun `scrubbing removes the content and the job but keeps the watch record`() =
        runBlocking<Unit> {
            seed("excluded", session = "s1", exitAt = OLD)

            db.unlinkedSpanDao().scrub("excluded")

            val span = db.watchSpanDao().getById("excluded")!!
            assertThat(span.captionText).isNull()
            assertThat(span.creatorHandle).isNull()
            assertThat(span.contentHash).isNull()
            assertThat(span.dwellMs).isEqualTo(DWELL)
            assertThat(db.ingestionJobDao().observeRecent(LIMIT).first()).isEmpty()
        }

    @Test
    fun `the caption walk returns only unlinked spans with a caption, after the cursor`() =
        runBlocking<Unit> {
            seed("a", session = "s1", exitAt = OLD)
            seed("b", session = "s1", exitAt = OLD)
            seed("linked", session = "s1", exitAt = OLD, memoryId = "mem-1")
            seed("no-caption", session = "s1", exitAt = OLD, caption = null)

            assertThat(db.unlinkedSpanDao().withCaptionAfter("", LIMIT).map { it.id })
                .containsExactly("a", "b")
                .inOrder()
            assertThat(db.unlinkedSpanDao().withCaptionAfter("a", LIMIT).map { it.id }).containsExactly("b")
        }

    private suspend fun seed(
        id: String,
        session: String,
        exitAt: Long,
        memoryId: String? = null,
        caption: String? = "a caption",
        source: String = "INSTAGRAM_REELS",
    ) {
        db.captureSessionDao().insertIfAbsent(
            CaptureSessionEntity(
                id = session,
                sourceApp = source,
                packageName = "com.example.reels",
                startedAt = 1L,
                endedAt = null,
                reelCount = 0,
            ),
        )
        db.watchSpanDao().upsert(
            WatchSpanEntity(
                id = id,
                sessionId = session,
                memoryId = memoryId,
                sourceApp = source,
                enterAt = exitAt - DWELL,
                exitAt = exitAt,
                dwellMs = DWELL,
                loopCount = 0,
                wasReplayed = false,
                interacted = false,
                interactions = "",
                exitVelocity = 0f,
                contentHash = "hash-$id",
                creatorHandle = "someone",
                captionText = caption,
                isAd = false,
                frameCount = 0,
                dwellBucket = "SHORT",
                deviceStillness = 0f,
                attentionScore = 0f,
            ),
        )
        db.ingestionJobDao().enqueue(
            IngestionJobEntity(
                id = "job-$id",
                idempotencyKey = "enrich:$id",
                watchSpanId = id,
                memoryId = null,
                status = "PENDING",
                attempts = 0,
                createdAt = 1L,
                updatedAt = 1L,
                nextAttemptAt = 1L,
                lastError = null,
            ),
        )
    }

    private companion object {
        const val DWELL = 10L
        const val OLD = 1_000L
        const val CUTOFF = 5_000L
        const val RECENT = 9_000L
        const val LIMIT = 100
    }
}
