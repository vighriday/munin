package app.munin.core.ml.provision

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A [ModelSource] backed by the APK's `assets/<assetDir>/` — the **bundled** half of the Hybrid delivery
 * decision. Zero network. Only models small enough to ship in-APK belong here (the tiny baseline
 * embedder); the large generative `.task`s are deliberately NOT bundled — they would blow the APK size
 * limit — and arrive via a staged or (consent-gated) network source instead.
 */
class AssetModelSource(
    context: Context,
    private val assetDir: String = "models",
) : ModelSource {
    private val assets = context.applicationContext.assets
    override val name: String = "asset"

    override suspend fun canProvide(fileName: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { assets.open("$assetDir/$fileName").use { } }.isSuccess
        }

    override suspend fun copyInto(
        fileName: String,
        dest: File,
    ) = withContext(Dispatchers.IO) {
        assets.open("$assetDir/$fileName").use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        Unit
    }
}
