package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.dao.SpanOfMemory
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import app.munin.core.database.entity.WatchSpanEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The memories a model should read again once one is allowed: a summary from Munin's rules (runner tier
 * ON_DEVICE_LOW) or no summary at all, never one a model already wrote. Runs on the JVM under Robolectric
 * with a framework (non-SQLCipher) in-memory database.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class RulesOnlyMemoriesTest {
    private lateinit var db: MuninDatabase

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MuninDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        runBlocking {
            db.captureSessionDao().insertIfAbsent(
                CaptureSessionEntity(
                    id = "sess",
                    sourceApp = "SAMPLE",
                    packageName = "app.munin",
                    startedAt = 1L,
                    endedAt = null,
                    reelCount = 0,
                ),
            )
            memory("rules", PersistedProvenance.ABSENT.copy(modelId = "munin-rules", runnerTier = "ON_DEVICE_LOW"))
            memory("none", PersistedProvenance.ABSENT)
            memory(
                "cloud",
                PersistedProvenance.ABSENT.copy(modelId = "gemini-3.5-flash-lite", runnerTier = "CLOUD_OPTIN"),
            )
            memory("gemma", PersistedProvenance.ABSENT.copy(modelId = "gemma-4", runnerTier = "ON_DEVICE_HIGH"))
            span("rules-old", memoryId = "rules", enterAt = 10L)
            span("rules-new", memoryId = "rules", enterAt = 20L)
            span("none-1", memoryId = "none", enterAt = 15L)
            span("cloud-1", memoryId = "cloud", enterAt = 30L)
            span("gemma-1", memoryId = "gemma", enterAt = 40L)
            span("unlinked", memoryId = null, enterAt = 50L)
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `rules and summary-less memories come back newest span first, model-written ones never`() {
        runBlocking {
            assertThat(db.watchSpanDao().spansOfRulesOnlyMemories())
                .containsExactly(
                    SpanOfMemory(spanId = "rules-new", memoryId = "rules"),
                    SpanOfMemory(spanId = "none-1", memoryId = "none"),
                    SpanOfMemory(spanId = "rules-old", memoryId = "rules"),
                ).inOrder()
        }
    }

    private suspend fun memory(
        id: String,
        summaryProvenance: PersistedProvenance,
    ) {
        db.memoryDao().upsert(
            MemoryObjectEntity(
                id = id,
                contentFingerprint = null,
                watchCount = 1,
                sourceApp = "SAMPLE",
                capturedAt = 1L,
                observationMode = "PASSIVE",
                sessionId = "sess",
                creatorId = null,
                creatorHandle = "someone",
                summary = if (summaryProvenance == PersistedProvenance.ABSENT) null else "a summary",
                summaryProvenance = summaryProvenance,
                transcriptProvenance = PersistedProvenance.ABSENT,
                onScreenTextProvenance = PersistedProvenance.ABSENT,
                topicProvenance = PersistedProvenance.ABSENT,
                transcript = null,
                onScreenText = null,
                topic = "topic",
                extractionKind = "OTHER",
                sensitivityCategory = "NONE",
                mediaBlobId = null,
                mediaMime = null,
                mediaSize = null,
                mediaDurationMs = null,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
    }

    private suspend fun span(
        id: String,
        memoryId: String?,
        enterAt: Long,
    ) {
        db.watchSpanDao().upsert(
            WatchSpanEntity(
                id = id,
                sessionId = "sess",
                memoryId = memoryId,
                sourceApp = "SAMPLE",
                enterAt = enterAt,
                exitAt = enterAt + 1,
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
            ),
        )
    }
}
