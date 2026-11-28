package app.munin.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.GraphEdgeEntity
import app.munin.core.database.entity.GraphNodeEntity
import app.munin.core.database.entity.IngestionJobEntity
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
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
 * Deleting a memory removes everything that could still reveal it: its graph node and edges, the
 * creator and topic nodes only it reached, its capture session once nothing else refers to it, and its
 * spans' queued ingestion jobs. Erase leaves none of those tables populated.
 *
 * Runs on the JVM under Robolectric with a framework (non-SQLCipher) in-memory database; the cascade is
 * plain SQL inside one transaction, independent of the cipher layer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class DeleteCompletenessTest {
    private lateinit var db: MuninDatabase
    private var ftsRows = 0L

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
    fun `deleting a memory removes its graph node, its edges and the nodes only it reached`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")
            seedMemory("mem-b", session = "sess-1", topic = "biryani")
            edge("mem-a", "creator:someone", "CREATED_BY")
            edge("mem-b", "creator:someone", "CREATED_BY")
            edge("mem-a", "topic:pasta", "BELONGS_TO_TOPIC")
            edge("mem-b", "topic:biryani", "BELONGS_TO_TOPIC")

            db.memoryDao().deleteWithDependents("mem-a")

            assertThat(db.graphNodeDao().getById("mem-a")).isNull()
            assertThat(db.graphNodeDao().getById("topic:pasta")).isNull() // only mem-a reached it
            assertThat(db.graphNodeDao().getById("creator:someone")).isNotNull() // mem-b still does
            assertThat(db.graphNodeDao().getById("mem-b")).isNotNull()
            assertThat(db.graphEdgeDao().edgesFrom("mem-a")).isEmpty()
            assertThat(db.graphEdgeDao().count()).isEqualTo(2L)
        }
    }

    @Test
    fun `deleting the last memory of a session removes the session row`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")

            db.memoryDao().deleteWithDependents("mem-a")

            assertThat(db.captureSessionDao().getById("sess-1")).isNull()
        }
    }

    @Test
    fun `deleting one of two memories in a session keeps the session row`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")
            seedMemory("mem-b", session = "sess-1", topic = "biryani")

            db.memoryDao().deleteWithDependents("mem-a")

            assertThat(db.captureSessionDao().getById("sess-1")).isNotNull()
        }
    }

    @Test
    fun `deleting a memory removes the queued jobs of its spans`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta", linkJob = false)
            assertThat(db.ingestionJobDao().getById("job-mem-a")?.memoryId).isNull()

            db.memoryDao().deleteWithDependents("mem-a")

            assertThat(db.ingestionJobDao().getById("job-mem-a")).isNull()
        }
    }

    @Test
    fun `saving a memory links its span's job to it`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")

            assertThat(db.ingestionJobDao().getById("job-mem-a")?.memoryId).isEqualTo("mem-a")
        }
    }

    @Test
    fun `removing one source deletes its memories with their dependents and nothing else`() {
        runBlocking {
            seedMemory("mem-sample", session = "sess-sample", topic = "dal", source = "SAMPLE")
            seedMemory("mem-real", session = "sess-real", topic = "pasta")
            assertThat(db.memoryDao().observeCountFromSource("SAMPLE").first()).isEqualTo(1)

            val removed = db.memoryDao().deleteFromSource("SAMPLE")

            assertThat(removed).isEqualTo(1)
            assertThat(db.memoryDao().getById("mem-sample")).isNull()
            assertThat(db.watchSpanDao().getById("span-mem-sample")).isNull()
            assertThat(db.ingestionJobDao().getById("job-mem-sample")).isNull()
            assertThat(db.captureSessionDao().getById("sess-sample")).isNull()
            assertThat(db.graphNodeDao().getById("mem-sample")).isNull()
            assertThat(db.memoryDao().observeCountFromSource("SAMPLE").first()).isEqualTo(0)
            assertThat(db.memoryDao().getById("mem-real")).isNotNull()
            assertThat(db.watchSpanDao().getById("span-mem-real")).isNotNull()
            assertThat(db.watchSpanDao().idsFromSource("SAMPLE")).isEmpty()
        }
    }

    @Test
    fun `erase everything also empties the graph and session tables`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")
            edge("mem-a", "creator:someone", "CREATED_BY")

            db.memoryDao().eraseEverything()

            assertThat(db.graphNodeDao().count()).isEqualTo(0L)
            assertThat(db.graphEdgeDao().count()).isEqualTo(0L)
            assertThat(db.captureSessionDao().count()).isEqualTo(0L)
            assertThat(db.memoryDao().countAll()).isEqualTo(0)
        }
    }

    @Test
    fun `deleting a memory clears what it sent but keeps the record that something was sent`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")
            db.aiEventDao().insert(flight("mem-a"))

            db.memoryDao().deleteWithDependents("mem-a")

            val row = db.aiEventDao().observeFlights(limit = 5).first().single()
            assertThat(row.payload).isNull()
            assertThat(row.payloadSha256).isNull()
            assertThat(row.memoryObjectId).isNull()
            assertThat(row.payloadBytes).isEqualTo(7L)
            assertThat(row.destination).isEqualTo("example.test")
        }
    }

    @Test
    fun `deleting a memory leaves what another memory sent`() {
        runBlocking {
            seedMemory("mem-a", session = "sess-1", topic = "pasta")
            seedMemory("mem-b", session = "sess-1", topic = "biryani")
            db.aiEventDao().insert(flight("mem-b"))

            db.memoryDao().deleteWithDependents("mem-a")

            val row = db.aiEventDao().observeFlights(limit = 5).first().single()
            assertThat(row.payload).isEqualTo("caption")
            assertThat(row.memoryObjectId).isEqualTo("mem-b")
        }
    }

    @Test
    fun `erase everything empties the ledger`() {
        runBlocking {
            db.aiEventDao().insert(flight("mem-a"))

            db.memoryDao().eraseEverything()

            assertThat(db.aiEventDao().observeFlights(limit = 5).first()).isEmpty()
        }
    }

    private fun flight(memoryId: String) =
        AiEventEntity(
            occurredAt = 1L,
            kind = "AI_CALL",
            outcome = "SERVED",
            task = "CARD_EXTRACT",
            route = "ONLY_IN_CLOUD",
            engine = "CLOUD",
            modelId = "model",
            inferenceMode = "ONLY_IN_CLOUD",
            reasonCodes = "CLOUD_NO_ON_DEVICE_MODEL",
            latencyMs = 10,
            estimatedTokens = 2,
            dataOrigin = "CREATOR_TEXT",
            leftDevice = true,
            destination = "example.test",
            payload = "caption",
            payloadBytes = 7,
            payloadSha256 = "digest",
            memoryObjectId = memoryId,
        )

    /**
     * A memory as capture produces it: session row, span, the span's queued job, then the memory saved
     * through the same atomic save the extraction sink uses, plus its graph node.
     */
    private suspend fun seedMemory(
        id: String,
        session: String,
        topic: String,
        linkJob: Boolean = true,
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
        val spanId = "span-$id"
        db.watchSpanDao().upsert(watchSpan(spanId, session, source))
        db.ingestionJobDao().enqueue(
            IngestionJobEntity(
                id = "job-$id",
                idempotencyKey = "enrich:$spanId",
                watchSpanId = spanId,
                memoryId = null,
                status = "PENDING",
                attempts = 0,
                createdAt = 1L,
                updatedAt = 1L,
                nextAttemptAt = 1L,
                lastError = null,
            ),
        )
        val memory = memoryObject(id, session, topic, source)
        if (linkJob) {
            val fts =
                MemoryFtsEntity(
                    rowId = ++ftsRows,
                    memoryId = id,
                    summary = topic,
                    transcript = null,
                    onScreenText = null,
                    topic = topic,
                )
            db.memoryDao().saveMemoryWithLink(memory, fts, spanId)
        } else {
            db.memoryDao().upsert(memory)
            db.memoryDao().linkSpanToMemory(spanId, id)
        }
        node(id, "MEMORY", topic)
        node("topic:$topic", "TOPIC", topic)
    }

    private suspend fun node(
        id: String,
        kind: String,
        label: String,
    ) = db.graphNodeDao().upsert(GraphNodeEntity(id = id, kind = kind, label = label, createdAt = 1L, updatedAt = 1L))

    private suspend fun edge(
        from: String,
        to: String,
        type: String,
    ) {
        if (db.graphNodeDao().getById(to) == null) node(to, if (to.startsWith("creator:")) "CREATOR" else "TOPIC", to)
        db.graphEdgeDao().insert(
            GraphEdgeEntity(
                id = "$from>$to",
                fromNodeId = from,
                toNodeId = to,
                type = type,
                confidence = 1f,
                createdAt = 1L,
            ),
        )
    }

    private fun memoryObject(
        id: String,
        session: String,
        topic: String,
        source: String,
    ) = MemoryObjectEntity(
        id = id,
        contentFingerprint = null,
        watchCount = 1,
        sourceApp = source,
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
        topic = topic,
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
        session: String,
        source: String,
    ) = WatchSpanEntity(
        id = id,
        sessionId = session,
        memoryId = null,
        sourceApp = source,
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
}
