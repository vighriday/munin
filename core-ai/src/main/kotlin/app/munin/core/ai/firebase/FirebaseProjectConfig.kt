package app.munin.core.ai.firebase

/**
 * The Firebase project this build talks to. The values come from `local.properties` or the environment
 * when the app is built, and none of them is committed. A build without them runs fully on the device
 * and reports the cloud as not configured.
 */
data class FirebaseProjectConfig(
    val apiKey: String,
    val appId: String,
    val projectId: String,
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank() && appId.isNotBlank() && projectId.isNotBlank()

    /** Names the project but never prints the key, so a logged config can't leak it. */
    override fun toString(): String = "FirebaseProjectConfig(projectId=$projectId, configured=$isConfigured)"
}

/** Which App Check provider attests this build to Firebase. */
enum class AppCheckMode {
    /** Debug and judge builds: the debug provider, with a registered token when the build carries one. */
    DEBUG,

    /** Release builds: Play Integrity. */
    PLAY_INTEGRITY,
}
