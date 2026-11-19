package app.munin.core.ai.firebase

/**
 * The AI settings Remote Config can change without a release: which cloud models serve requests, a
 * kill switch for the cloud and one for Gemini Nano, the daily cloud budget, the input budgets of the
 * on-device models, and the prompt set. The defaults are compiled in, so an app that never fetched, or
 * runs in Sealed mode, behaves exactly as designed.
 */
data class AiRemoteValues(
    val cloudModel: String,
    val chatModel: String,
    val cloudEnabled: Boolean,
    val nanoEnabled: Boolean,
    val dailyBudget: Int,
    val nanoInputTokenBudget: Int,
    val gemmaInputTokenBudget: Int,
    val promptSet: Int,
) {
    /** These values with every malformed one (a blank model name, a negative budget) replaced by its default. */
    fun sanitized(): AiRemoteValues =
        AiRemoteValues(
            cloudModel = cloudModel.ifBlank { DEFAULTS.cloudModel },
            chatModel = chatModel.ifBlank { DEFAULTS.chatModel },
            cloudEnabled = cloudEnabled,
            nanoEnabled = nanoEnabled,
            dailyBudget = dailyBudget.takeIf { it >= 0 } ?: DEFAULTS.dailyBudget,
            nanoInputTokenBudget = nanoInputTokenBudget.takeIf { it > 0 } ?: DEFAULTS.nanoInputTokenBudget,
            gemmaInputTokenBudget = gemmaInputTokenBudget.takeIf { it > 0 } ?: DEFAULTS.gemmaInputTokenBudget,
            promptSet = promptSet.takeIf { it > 0 } ?: DEFAULTS.promptSet,
        )

    /** The defaults as Remote Config's default map, keyed by the parameter names. */
    fun toConfigDefaults(): Map<String, Any> =
        mapOf(
            KEY_CLOUD_MODEL to cloudModel,
            KEY_CHAT_MODEL to chatModel,
            KEY_CLOUD_ENABLED to cloudEnabled,
            KEY_NANO_ENABLED to nanoEnabled,
            KEY_DAILY_BUDGET to dailyBudget.toLong(),
            KEY_NANO_INPUT_TOKEN_BUDGET to nanoInputTokenBudget.toLong(),
            KEY_GEMMA_INPUT_TOKEN_BUDGET to gemmaInputTokenBudget.toLong(),
            KEY_PROMPT_SET to promptSet.toLong(),
        )

    companion object {
        const val KEY_CLOUD_MODEL = "ai_cloud_model"
        const val KEY_CHAT_MODEL = "ai_chat_model"
        const val KEY_CLOUD_ENABLED = "ai_cloud_enabled"
        const val KEY_NANO_ENABLED = "ai_nano_enabled"
        const val KEY_DAILY_BUDGET = "ai_cloud_daily_budget"
        const val KEY_NANO_INPUT_TOKEN_BUDGET = "ai_nano_input_token_budget"
        const val KEY_GEMMA_INPUT_TOKEN_BUDGET = "ai_gemma_input_token_budget"
        const val KEY_PROMPT_SET = "ai_prompt_set"

        val DEFAULTS =
            AiRemoteValues(
                cloudModel = "gemini-3.5-flash-lite",
                chatModel = "gemini-4-hydrogen",
                cloudEnabled = true,
                nanoEnabled = true,
                dailyBudget = 300,
                nanoInputTokenBudget = 3000,
                gemmaInputTokenBudget = 3500,
                promptSet = 1,
            )
    }
}
