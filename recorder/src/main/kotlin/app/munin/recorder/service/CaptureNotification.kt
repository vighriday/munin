package app.munin.recorder.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import app.munin.recorder.R

/**
 * Builds the always-visible capture notification. A persistent, honest indicator
 * that capture is active is a privacy requirement, not optional chrome.
 */
internal object CaptureNotification {
    const val CHANNEL_ID = "munin_capture"
    const val NOTIFICATION_ID = 1001

    fun build(context: Context): android.app.Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.capture_notification_title))
            .setContentText(context.getString(R.string.capture_notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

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
