package app.munin.recorder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.munin.recorder.R

/**
 * Builds the always-visible capture notification. A persistent, honest indicator
 * that capture is active is a privacy requirement, not optional chrome.
 */
internal object CaptureNotification {
    const val CHANNEL_ID = "munin_capture"
    const val NOTIFICATION_ID = 1001
    const val PAUSED_NOTIFICATION_ID = 1002

    private const val REQUEST_OPEN = 1
    private const val REQUEST_STOP = 2
    private const val REQUEST_REPOST = 3
    private const val REQUEST_RESUME = 4
    private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun build(context: Context): Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.capture_notification_title))
            .setContentText(context.getString(R.string.capture_notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // Android may otherwise hold a foreground notification back for up to ten seconds.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            // Android 14 lets the user swipe this away. Capture must not keep running unseen.
            .setDeleteIntent(serviceAction(context, CaptureService.ACTION_REPOST_INDICATOR, REQUEST_REPOST))
            .addAction(
                0,
                context.getString(R.string.capture_notification_stop),
                serviceAction(context, CaptureService.ACTION_STOP, REQUEST_STOP),
            ).build()
    }

    /** Tells the user capture stopped without their asking, with one tap to bring it back. */
    fun postPaused(context: Context) {
        ensureChannel(context)
        val resume =
            PendingIntent.getForegroundService(
                context,
                REQUEST_RESUME,
                Intent(context, CaptureService::class.java),
                PENDING_FLAGS,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.capture_paused_title))
                .setContentText(context.getString(R.string.capture_paused_text))
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(resume)
                .build()
        context.getSystemService(NotificationManager::class.java)?.notify(PAUSED_NOTIFICATION_ID, notification)
    }

    fun cancelPaused(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(PAUSED_NOTIFICATION_ID)
    }

    /** Whether Android will actually show this notification: not blocked for the app or its channel. */
    fun canShow(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun openApp(context: Context): PendingIntent {
        val launch =
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(context.packageName)
        return PendingIntent.getActivity(context, REQUEST_OPEN, launch, PENDING_FLAGS)
    }

    private fun serviceAction(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            Intent(context, CaptureService::class.java).setAction(action),
            PENDING_FLAGS,
        )

    private fun ensureChannel(context: Context) {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.capture_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
