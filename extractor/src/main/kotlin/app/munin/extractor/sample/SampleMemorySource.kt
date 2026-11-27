package app.munin.extractor.sample

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Where the sample memory is read from, and the package the sample sessions are recorded under. */
interface SampleMemorySource {
    /** Munin's own package: the sample reels come from Munin, not from any capture app. */
    val packageName: String

    /** The sample memory file's JSON. */
    fun read(): String
}

/** The sample memory bundled among this module's assets. */
internal class SampleMemoryAsset
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : SampleMemorySource {
        override val packageName: String get() = context.packageName

        override fun read(): String =
            context.assets.open(SampleMemoryFile.ASSET_NAME).bufferedReader().use { it.readText() }
    }
