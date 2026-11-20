package app.munin.core.ai.firebase

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiRemoteValuesTest {
    @Test
    fun `the defaults are the designed values`() {
        val d = AiRemoteValues.DEFAULTS

        assertThat(d.cloudModel).isEqualTo("gemini-3.5-flash-lite")
        assertThat(d.chatModel).isEqualTo("gemini-4-hydrogen")
        assertThat(d.cloudEnabled).isTrue()
        assertThat(d.nanoEnabled).isTrue()
        assertThat(d.dailyBudget).isEqualTo(300)
        assertThat(d.nanoInputTokenBudget).isEqualTo(3000)
        assertThat(d.gemmaInputTokenBudget).isEqualTo(3500)
        assertThat(d.promptSet).isEqualTo(1)
    }

    @Test
    fun `the Remote Config defaults use the parameter names`() {
        assertThat(AiRemoteValues.DEFAULTS.toConfigDefaults())
            .containsExactly(
                "ai_cloud_model", "gemini-3.5-flash-lite",
                "ai_chat_model", "gemini-4-hydrogen",
                "ai_cloud_enabled", true,
                "ai_nano_enabled", true,
                "ai_cloud_daily_budget", 300L,
                "ai_nano_input_token_budget", 3000L,
                "ai_gemma_input_token_budget", 3500L,
                "ai_prompt_set", 1L,
            )
    }

    @Test
    fun `a zero budget is valid and a non-positive token budget is not`() {
        val served = AiRemoteValues.DEFAULTS.copy(dailyBudget = 0, nanoInputTokenBudget = 0, promptSet = -1)

        assertThat(served.sanitized())
            .isEqualTo(AiRemoteValues.DEFAULTS.copy(dailyBudget = 0))
    }
}
