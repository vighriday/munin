package app.munin.extractor.sample

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `shared/sample-memory.json`: original, synthetic reels written for Munin. The web app reads the same
 * file, so both platforms show the same reels. Times are relative to when the sample is loaded.
 */
@Serializable
internal class SampleMemoryFile(
    val version: Int,
    val reels: List<SampleReel>,
) {
    companion object {
        /** The file's name among the module's assets. Gradle copies it there from `shared/`. */
        const val ASSET_NAME = "sample-memory.json"

        private val FileJson = Json { ignoreUnknownKeys = true }

        fun parse(json: String): SampleMemoryFile = FileJson.decodeFromString(serializer(), json)
    }
}

/** One sample reel: what a captured reel would carry, and how it was watched. */
@Serializable
internal class SampleReel(
    val id: String,
    val creator: String,
    val caption: String,
    val hashtags: List<String>,
    val hoursAgo: Double,
    val dwellSeconds: Double,
    val rewatched: Boolean,
    val saved: Boolean,
) {
    /** The caption as the reel's page shows it, hashtags on their own line at the end. */
    val fullCaption: String
        get() = if (hashtags.isEmpty()) caption else caption + "\n" + hashtags.joinToString(" ")
}
