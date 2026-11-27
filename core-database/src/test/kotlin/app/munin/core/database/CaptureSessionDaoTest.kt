package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.WatchSpanEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A process death leaves the sitting it interrupted marked open, and the Consumed panel would show it
 * in progress forever. On connect such sessions are closed where their last saved reel ended.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class CaptureSessionDaoTest {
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
    fun `a stranded session ends at its last reel's exit, or at its start when it saved none`() =
        runBlocking<Unit> {
            session("with-reels", startedAt = 1_000)
            span("r1", session = "with-reels", exitAt = 40_000)
            span("r2", session = "with-reels", exitAt = 41_000)
            session("empty", startedAt = 5_000)

            val closed = db.captureSessionDao().closeStale(keepId = null)

            assertThat(closed).isEqualTo(2)
            assertThat(db.captureSessionDao().getById("with-reels")?.endedAt).isEqualTo(41_000)
            assertThat(db.captureSessionDao().getById("empty")?.endedAt).isEqualTo(5_000)
        }

    @Test
    fun `an ended session and the live one are left alone`() =
        runBlocking<Unit> {
            session("ended", startedAt = 1_000, endedAt = 9_000)
            span("r1", session = "ended", exitAt = 8_000)
            session("live", startedAt = 50_000)

            val closed = db.captureSessionDao().closeStale(keepId = "live")

            assertThat(closed).isEqualTo(0)
            assertThat(db.captureSessionDao().getById("ended")?.endedAt).isEqualTo(9_000)
            assertThat(db.captureSessionDao().getById("live")?.endedAt).isNull()
        }

    private suspend fun session(
        id: String,
        startedAt: Long,
        endedAt: Long? = null,
    ) {
        db.captureSessionDao().insertIfAbsent(
            CaptureSessionEntity(
                id = id,
                sourceApp = "INSTAGRAM_REELS",
                packageName = "com.example.reels",
                startedAt = startedAt,
                endedAt = endedAt,
                reelCount = 0,
            ),
        )
    }

    private suspend fun span(
        id: String,
        session: String,
        exitAt: Long,
    ) {
        db.watchSpanDao().upsert(
            WatchSpanEntity(
                id = id,
                sessionId = session,
                memoryId = null,
                sourceApp = "INSTAGRAM_REELS",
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
                captionText = "a caption",
                isAd = false,
                frameCount = 0,
                dwellBucket = "BRIEF",
                deviceStillness = 0f,
                attentionScore = 0f,
            ),
        )
    }

    private companion object {
        const val DWELL = 3_000L
    }
}
