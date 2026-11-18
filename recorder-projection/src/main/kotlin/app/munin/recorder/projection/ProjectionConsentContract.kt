package app.munin.recorder.projection

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import androidx.activity.result.contract.ActivityResultContract

/** A granted screen-capture token — the (resultCode, data) pair MediaProjection needs. */
data class ProjectionGrant(
    val resultCode: Int,
    val data: Intent,
)

/**
 * Wraps `MediaProjectionManager.createScreenCaptureIntent()` as an [ActivityResultContract].
 * The system consent dialog is mandatory per capture Session; a null result means the user declined,
 * and pixel capture stays off (fail-closed). Nothing starts until the user explicitly grants.
 */
class ProjectionConsentContract : ActivityResultContract<Unit, ProjectionGrant?>() {
    override fun createIntent(
        context: Context,
        input: Unit,
    ): Intent {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        return manager.createScreenCaptureIntent()
    }

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): ProjectionGrant? =
        if (resultCode == Activity.RESULT_OK && intent != null) {
            ProjectionGrant(resultCode, intent)
        } else {
            null
        }
}
