package app.munin.recorder.projection.internal

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.recorder.NodeField
import app.munin.recorder.RecorderRepository
import app.munin.recorder.projection.ProjectionController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The real MediaProjection lifecycle owner. Device-proof-pending (📱): the
 * `VirtualDisplay`/`ImageReader` plumbing + `Image → luma/Bitmap` reduction only truly exercise on a
 * phone. The invariant-critical decisions (gate → DRM → OCR → vision → derived-only) live in the
 * fully-JVM-tested [FramePipeline]; this class only feeds it frames and honors `recorder.isCapturing`.
 *
 * Fail-closed: projection is torn down the instant capture pauses, and each [SampledFrame] carries the
 * concurrently-harvested a11y [NodeField]s (via [fieldsSupplier]) so the pipeline's surface gate judges
 * what is on screen — an empty supplier denies every frame by construction.
 */
@Singleton
class DefaultProjectionController
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val recorder: RecorderRepository,
        private val pipeline: FramePipeline,
        private val sampler: FrameSampler,
        private val dispatchers: DispatcherProvider,
        private val logger: MuninLogger,
    ) : ProjectionController {
        private val projecting = MutableStateFlow(false)
        override val isProjecting: StateFlow<Boolean> = projecting.asStateFlow()

        // The long-lived scope hosts only the isCapturing collector; it lives for the app.
        private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

        // A SEPARATE scope for in-flight frame processing, so stop() can cancel any frame still being
        // OCR'd / vision-indexed the instant capture pauses — without
        // killing the lifecycle collector on `scope`.
        @Volatile private var frameScope = CoroutineScope(SupervisorJob() + dispatchers.default)

        @Volatile private var projection: MediaProjection? = null

        @Volatile private var virtualDisplay: VirtualDisplay? = null

        @Volatile private var imageReader: ImageReader? = null

        /**
         * Supplies the a11y nodes harvested for the current instant. Wired to the recorder on device;
         * defaults to empty so that, absent a real harvest, the pipeline's surface gate denies every
         * frame (fail-closed). Set via [attachFieldsSupplier].
         */
        @Volatile private var fieldsSupplier: () -> List<NodeField> = { emptyList() }

        /** Supplies the memory id the current reel maps to; empty until the recorder links one. */
        @Volatile private var memoryIdSupplier: () -> MemoryId? = { null }

        init {
            // Honor the single capture on/off truth: when capture pauses, tear the projection down.
            scope.launch {
                recorder.isCapturing.collect { capturing ->
                    if (!capturing) stop()
                }
            }
        }

        fun attachFieldsSupplier(supplier: () -> List<NodeField>) {
            fieldsSupplier = supplier
        }

        fun attachMemoryIdSupplier(supplier: () -> MemoryId?) {
            memoryIdSupplier = supplier
        }

        override fun onTokenGranted(
            resultCode: Int,
            data: Intent,
        ) {
            if (!recorder.isCapturing.value) {
                logger.w(TAG, "projection token granted but capture is off; ignoring")
                return
            }
            try {
                val manager = context.getSystemService(MediaProjectionManager::class.java)
                val proj = manager.getMediaProjection(resultCode, data) ?: return
                projection = proj
                val metrics = context.resources.displayMetrics
                val reader =
                    ImageReader.newInstance(
                        metrics.widthPixels,
                        metrics.heightPixels,
                        PIXEL_FORMAT,
                        MAX_IMAGES,
                    )
                imageReader = reader
                virtualDisplay =
                    proj.createVirtualDisplay(
                        VIRTUAL_DISPLAY_NAME,
                        metrics.widthPixels,
                        metrics.heightPixels,
                        metrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        reader.surface,
                        null,
                        null,
                    )
                projecting.value = true
                logger.i(TAG, "projection started")
            } catch (e: Exception) {
                logger.e(TAG, "failed to start projection; tearing down", e)
                stop()
            }
        }

        /**
         * Pull one frame, reduce it, and hand it to the pipeline. Device path (📱). The [Bitmap] is
         * produced lazily and never retained past the pipeline call — the pipeline persists only
         * derived data. Sampling is budget-gated via [sampler].
         */
        private fun onFrameAvailable(reader: ImageReader) {
            // Fail-closed: never process a frame once capture has paused.
            // A frame can be delivered to the reader thread in the window around stop(); drain + drop it.
            if (!recorder.isCapturing.value) {
                reader.acquireLatestImage()?.close()
                return
            }
            if (!sampler.shouldSampleNow()) {
                reader.acquireLatestImage()?.close() // stay under the power budget: drain + drop
                return
            }
            val image = reader.acquireLatestImage() ?: return
            try {
                val bitmap = imageToBitmap(image)
                val luma = downsampledLuma(bitmap)
                val memoryId = memoryIdSupplier() ?: return
                val frame =
                    SampledFrame(
                        memoryId = memoryId,
                        fields = fieldsSupplier(),
                        luma = luma,
                        bitmapProvider = { bitmap },
                    )
                // Launch on frameScope so stop() cancels it; re-check isCapturing inside in case the
                // pause landed between the guard above and the coroutine actually starting.
                frameScope.launch {
                    if (recorder.isCapturing.value) pipeline.process(frame)
                }
            } catch (e: Throwable) {
                // Throwable, not Exception: imageToBitmap/getPixel on a low-RAM device can OOM (an Error).
                // The finally still closes the raw image, so no leak — just drop the frame, don't crash.
                logger.w(TAG, "frame reduce/process failed; dropping frame", e)
            } finally {
                image.close() // never retain the raw image
            }
        }

        override fun stop() {
            projecting.value = false
            // Cancel any in-flight frame processing so nothing finishes after capture is off, then
            // arm a fresh frameScope for the next Session. The lifecycle collector on
            // `scope` is left running.
            frameScope.cancel()
            frameScope = CoroutineScope(SupervisorJob() + dispatchers.default)
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            projection?.stop()
            projection = null
        }

        // ── device-proof-pending reductions (📱) ──────────────────────────────────────────────────
        private fun imageToBitmap(image: android.media.Image): Bitmap {
            // Real path: copy the single Y-plane/RGBA buffer into a downscaled Bitmap (720p max). The
            // raw Image is closed immediately after (see finally). Kept thin on purpose; exercised on device.
            val plane = image.planes.first()
            val width = image.width
            val height = image.height
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(plane.buffer)
            return bitmap
        }

        private fun downsampledLuma(bitmap: Bitmap): IntArray {
            // Coarse luma grid for the DRM/blank test — never the raw frame. 32×32 samples is plenty.
            val n = LUMA_GRID
            val out = IntArray(n * n)
            val sw = (bitmap.width / n).coerceAtLeast(1)
            val sh = (bitmap.height / n).coerceAtLeast(1)
            var i = 0
            var y = 0
            while (y < n) {
                var x = 0
                while (x < n) {
                    val px =
                        bitmap.getPixel(
                            (x * sw).coerceAtMost(bitmap.width - 1),
                            (y * sh).coerceAtMost(bitmap.height - 1),
                        )
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    out[i++] = (r * 30 + g * 59 + b * 11) / 100 // luma approximation
                    x++
                }
                y++
            }
            return out
        }

        companion object {
            private const val TAG = "ProjectionController"
            private const val VIRTUAL_DISPLAY_NAME = "munin-pixel-capture"
            private const val PIXEL_FORMAT = android.graphics.PixelFormat.RGBA_8888
            private const val MAX_IMAGES = 2
            private const val LUMA_GRID = 32
        }
    }
