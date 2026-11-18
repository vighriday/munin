package app.munin.recorder.projection

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat

/**
 * The always-visible indicator that VISUAL (screen-pixel) capture is active — distinct from the a11y
 * capture notification so the user can always tell when Munin is reading screen pixels, not just text.
 * A persistent, honest indicator is a privacy requirement for MediaProjection, not optional chrome.
 */
internal object ProjectionNotification {
    const val CHANNEL_ID = "munin_visual_capture"
    const val NOTIFICATION_ID = 1002

    fun build(context: Context): android.app.Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Munin — visual capture on")
            .setContentText("Reading screen text on the Reels/Shorts player. Nothing leaves your device.")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun ensureChannel(context: Context) {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Visual capture",
                NotificationManager.IMPORTANCE_LOW,
            )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
