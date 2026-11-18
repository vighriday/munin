package app.munin.core.ml.provision

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A [ModelSource] backed by a plain directory a `.task` can be dropped into WITHOUT the app ever
 * touching the network — an `adb push`, an MDM/OEM system image, or a file manager. On device this is
 * wired to the app's external files dir (`/sdcard/Android/data/<pkg>/files/<staging>/`), which `adb
 * push` can write to without root. This is the zero-egress way to get the real model onto a device to
 * prove the EmbeddingGemma / Gemma pipeline end-to-end before any download path exists.
 *
 * Pure `java.io.File` (no Android dependency) so it is unit-testable directly.
 */
class StagedModelSource(
    private val stagingDir: File,
    override val name: String = "staged",
) : ModelSource {
    override suspend fun canProvide(fileName: String): Boolean =
        withContext(Dispatchers.IO) {
            val f = File(stagingDir, fileName)
            f.isFile && f.length() > 0L
        }

    override suspend fun copyInto(
        fileName: String,
        dest: File,
    ) = withContext(Dispatchers.IO) {
        File(stagingDir, fileName).inputStream().use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        Unit
    }
}
