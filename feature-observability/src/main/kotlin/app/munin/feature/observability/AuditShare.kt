package app.munin.feature.observability

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.munin.observability.export.AuditExportWriter
import java.io.File

/**
 * Android glue for the God View "Export" action: resolves the app's private audit directory,
 * and turns a written export into a share-sheet [Intent] via a [FileProvider] grant. Kept apart
 * from the ViewModel so all framework (Context/Intent/FileProvider) stays out of the domain and
 * the writer itself remains JVM-testable.
 */
object AuditShare {
    /** The fixed on-device location exports are written to (`filesDir/audit`). */
    fun exportDir(context: Context): File = File(context.filesDir, "audit")

    /**
     * Build a chooser [Intent] that shares the exported JSON [file] (the timestamped snapshot).
     * Uses the app's `${applicationId}.fileprovider` authority so the receiving app gets a
     * temporary read grant — no world-readable file, no `file://` exposure.
     *
     * The subject and the chooser title are drawn by whatever app receives the share, so they are
     * localized like any other copy the user reads.
     */
    fun shareIntent(
        context: Context,
        result: AuditExportWriter.Result,
    ): Intent {
        val uri =
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                result.snapshot,
            )
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_SUBJECT,
                    context.resources.getQuantityString(
                        R.plurals.god_view_export_subject,
                        result.recordCount,
                        result.recordCount,
                    ),
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        return Intent.createChooser(send, context.getString(R.string.god_view_export_chooser))
    }
}
