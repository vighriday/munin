package app.munin.core.routing

/**
 * Names a Gemini Nano model from what AICore reports it is running, never from what was asked for. A
 * preview request can be served by the same model as stable during a transition, so the request says
 * nothing about the answer. A model id is `gemini-nano:<AICore's base model name>`, for example
 * `gemini-nano:nano-v4-full`, or plain `gemini-nano` when AICore could not say.
 */
object GeminiNanoModel {
    /** The id of a Gemini Nano whose version could not be established. */
    const val UNIDENTIFIED_ID = "gemini-nano"

    private const val PLAIN_NAME = "Gemini Nano"
    private const val BASE_NAME_SEPARATOR = ":"
    private val VERSIONED_BASE_NAME = Regex("nano-v(\\d+)(?:-(full|fast))?")

    /** The id to record for [baseModelName], the name AICore reports. */
    fun idFor(baseModelName: String?): String {
        val name = baseModelName?.trim().orEmpty()
        return if (name.isEmpty()) UNIDENTIFIED_ID else "$UNIDENTIFIED_ID$BASE_NAME_SEPARATOR$name"
    }

    /** The major version [modelId] establishes, such as 4, or null when it establishes none. */
    fun version(modelId: String?): Int? = versioned(modelId)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * The name to show for [modelId], such as "Gemini Nano 4 Full" or "Gemini Nano 3". An id that doesn't
     * establish a version reads as plain "Gemini Nano", so an older model is never called a newer one.
     */
    fun displayName(modelId: String?): String {
        val match = versioned(modelId) ?: return PLAIN_NAME
        val version = match.groupValues[1].toIntOrNull() ?: return PLAIN_NAME
        val variant = match.groupValues[2].replaceFirstChar(Char::uppercase)
        return if (variant.isEmpty()) "$PLAIN_NAME $version" else "$PLAIN_NAME $version $variant"
    }

    private fun versioned(modelId: String?): MatchResult? {
        val prefix = UNIDENTIFIED_ID + BASE_NAME_SEPARATOR
        if (modelId == null || !modelId.startsWith(prefix)) return null
        return VERSIONED_BASE_NAME.matchEntire(modelId.removePrefix(prefix))
    }
}
