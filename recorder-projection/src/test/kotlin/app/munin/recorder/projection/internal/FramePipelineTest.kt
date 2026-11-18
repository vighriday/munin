package app.munin.recorder.projection.internal

import android.graphics.Bitmap
import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.MediaSignalDao
import app.munin.core.database.entity.MediaSignalEntity
import app.munin.core.ml.OcrEngine
import app.munin.core.ml.RecognizedText
import app.munin.core.model.MemoryId
import app.munin.recorder.NodeField
import app.munin.vault.Neighbor
import app.munin.vault.VisionVectorIndex
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class FramePipelineTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-19T00:00:00Z")
        }
    private val dispatchers =
        object : DispatcherProvider {
            override val io = Dispatchers.Unconfined
            override val default = Dispatchers.Unconfined
            override val main = Dispatchers.Unconfined
        }
    private val logger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) {}

            override fun i(
                tag: String,
                message: String,
            ) {}

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) {}

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) {}
        }

    /** Records whether recognize() ran, so we can prove ML never runs on a gated-out frame. */
    private class RecordingOcr(
        private val result: List<RecognizedText> = emptyList(),
        private val throwIt: Boolean = false,
    ) :
        OcrEngine {
        var wasCalled = false

        override suspend fun recognize(frame: Bitmap): List<RecognizedText> {
            wasCalled = true
            if (throwIt) throw OutOfMemoryError("simulated OOM")
            return result
        }
    }

    /** Records whether the vision index was written, so we can prove no vision on a gated/DRM frame. */
    private class RecordingVision : VisionVectorIndex {
        var indexCalls = 0

        override suspend fun index(
            id: MemoryId,
            bitmap: Bitmap,
        ): AppResult<Unit> {
            indexCalls++
            return Unit.asSuccess()
        }

        override suspend fun query(
            bitmap: Bitmap,
            k: Int,
        ): AppResult<List<Neighbor>> = emptyList<Neighbor>().asSuccess()

        override suspend fun remove(id: MemoryId): AppResult<Unit> = Unit.asSuccess()

        override suspend fun size(): Long = indexCalls.toLong()
    }

    private class RecordingSignals : MediaSignalDao {
        val inserted = mutableListOf<MediaSignalEntity>()

        override suspend fun insertAll(signals: List<MediaSignalEntity>) {
            inserted += signals
        }

        override suspend fun forMemory(memoryObjectId: String): List<MediaSignalEntity> =
            inserted.filter { it.memoryObjectId == memoryObjectId }

        override suspend fun deleteByMemory(memoryObjectId: String) {
            inserted.removeAll { it.memoryObjectId == memoryObjectId }
        }
    }

    private fun pipeline(
        ocr: OcrEngine = RecordingOcr(),
        vision: VisionVectorIndex = RecordingVision(),
        signals: MediaSignalDao = RecordingSignals(),
    ) = FramePipeline(ocr, vision, signals, dispatchers, clock, logger)

    private fun realBitmap(): Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    private fun frame(
        fields: List<NodeField>,
        luma: IntArray = variedLuma(),
    ) = SampledFrame(MemoryId.new(), fields, luma) { realBitmap() }

    // Real IG Reels player fingerprint: player container + author component (see SurfaceClassifier).
    private fun reelFields() =
        listOf(
            NodeField(viewId = "com.instagram.android:id/clips_video_container"),
            NodeField(viewId = "com.instagram.android:id/clips_author_username", text = "@chef"),
        )

    // A DM/chat surface — must be denied.
    private fun chatFields() =
        listOf(
            NodeField(viewId = "com.instagram.android:id/direct_thread_toggle"),
            NodeField(viewId = "com.instagram.android:id/message_list"),
        )

    private fun variedLuma() = IntArray(1024) { (it * 37) % 256 }

    @Test
    fun `a non-REEL_PLAYER surface is gated out BEFORE any ML runs`() =
        runTest {
            val ocr = RecordingOcr()
            val vision = RecordingVision()
            val outcome = pipeline(ocr = ocr, vision = vision).process(frame(chatFields()))
            assertThat(outcome).isEqualTo(FrameOutcome.GatedOut)
            assertThat(ocr.wasCalled).isFalse() // ML never ran
            assertThat(vision.indexCalls).isEqualTo(0)
        }

    @Test
    fun `a DRM-black frame is marked vision_unavailable, no vision, no OCR`() =
        runTest {
            val ocr = RecordingOcr()
            val vision = RecordingVision()
            val outcome =
                pipeline(ocr = ocr, vision = vision)
                    .process(frame(reelFields(), luma = IntArray(1024) { 0 }))
            assertThat(outcome).isEqualTo(FrameOutcome.VisionUnavailable)
            assertThat(ocr.wasCalled).isFalse()
            assertThat(vision.indexCalls).isEqualTo(0)
        }

    @Test
    fun `a valid reel frame runs OCR + vision and persists ONLY derived rows`() =
        runTest {
            val signals = RecordingSignals()
            val vision = RecordingVision()
            val ocr = RecordingOcr(result = listOf(RecognizedText("cacio e pepe", 0.9f)))
            val outcome = pipeline(ocr = ocr, vision = vision, signals = signals).process(frame(reelFields()))
            assertThat(outcome).isInstanceOf(FrameOutcome.Processed::class.java)
            assertThat(signals.inserted).hasSize(1) // OCR row persisted (derived text only)
            assertThat(signals.inserted.single().valueText).isEqualTo("cacio e pepe")
            assertThat(vision.indexCalls).isEqualTo(1) // 512-d vector persisted via the index
        }

    @Test
    fun `OCR failure degrades — still persists vision, never throws`() =
        runTest {
            val vision = RecordingVision()
            val outcome =
                pipeline(ocr = RecordingOcr(throwIt = true), vision = vision).process(frame(reelFields()))
            assertThat(outcome).isInstanceOf(FrameOutcome.Processed::class.java) // did not crash
            assertThat(vision.indexCalls).isEqualTo(1) // vision still ran despite OCR OOM
        }

    @Test
    fun `a DB failure persisting OCR degrades — never crashes capture`() =
        runTest {
            val throwingSignals =
                object : MediaSignalDao {
                    override suspend fun insertAll(signals: List<MediaSignalEntity>) =
                        throw RuntimeException("disk full")

                    override suspend fun forMemory(memoryObjectId: String) = emptyList<MediaSignalEntity>()

                    override suspend fun deleteByMemory(memoryObjectId: String) {}
                }
            val vision = RecordingVision()
            val outcome =
                pipeline(
                    ocr = RecordingOcr(result = listOf(RecognizedText("text", 0.9f))),
                    vision = vision,
                    signals = throwingSignals,
                ).process(frame(reelFields()))
            assertThat(outcome).isInstanceOf(FrameOutcome.Processed::class.java) // did not crash
            assertThat(vision.indexCalls).isEqualTo(1) // vision still ran despite the OCR-persist failure
        }
}
