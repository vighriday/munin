package app.munin.recorder.projection

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import app.munin.core.common.MuninLogger
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The `mediaProjection`-typed foreground service that hosts pixel capture. Started only
 * AFTER the user grants the per-session projection consent, and only when the user has enabled visual
 * capture. Fails closed if the FGS start is refused (OEM / API 31+ background restriction), mirroring
 * [app.munin.recorder.service.CaptureService]. Holds an always-visible "visual capture on" indicator.
 */
@AndroidEntryPoint
class PixelCaptureService : Service() {
    @Inject
    lateinit var controller: ProjectionController

    @Inject
    lateinit var logger: MuninLogger

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int =
        try {
            startForeground(ProjectionNotification.NOTIFICATION_ID, ProjectionNotification.build(this))
            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
            val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
            if (resultCode != 0 && data != null) {
                controller.onTokenGranted(resultCode, data)
            } else {
                logger.w(TAG, "no projection token in start intent; stopping")
                stopSelf()
            }
            START_STICKY
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException (API 31+) or OEM restriction — fail closed.
            logger.e(TAG, "mediaProjection FGS start refused; pixel capture not started", e)
            stopSelf()
            START_NOT_STICKY
        }

    override fun onDestroy() {
        controller.stop()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PixelCaptureService"
        const val EXTRA_RESULT_CODE = "app.munin.projection.RESULT_CODE"
        const val EXTRA_RESULT_DATA = "app.munin.projection.RESULT_DATA"

        /** Start the service with a granted projection token. Returns false if the FGS start is refused. */
        fun start(
            context: Context,
            resultCode: Int,
            data: Intent,
        ): Boolean =
            try {
                val intent =
                    Intent(context, PixelCaptureService::class.java)
                        .putExtra(EXTRA_RESULT_CODE, resultCode)
                        .putExtra(EXTRA_RESULT_DATA, data)
                context.startForegroundService(intent)
                true
            } catch (e: Exception) {
                false
            }

        /** Stop pixel capture (tears the projection down via onDestroy). */
        fun stop(context: Context) {
            context.stopService(Intent(context, PixelCaptureService::class.java))
        }
    }
}
