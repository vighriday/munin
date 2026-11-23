package app.munin.core.routing

import app.munin.core.model.RunnerTier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GeminiNanoModelTest {
    @Test
    fun `an id carries the name aicore reported`() {
        assertThat(GeminiNanoModel.idFor("nano-v4-full")).isEqualTo("gemini-nano:nano-v4-full")
        assertThat(GeminiNanoModel.idFor(" nano-v3 ")).isEqualTo("gemini-nano:nano-v3")
    }

    @Test
    fun `no name gives the plain id`() {
        assertThat(GeminiNanoModel.idFor(null)).isEqualTo("gemini-nano")
        assertThat(GeminiNanoModel.idFor("  ")).isEqualTo("gemini-nano")
    }

    @Test
    fun `nano 4 is named with its variant`() {
        assertThat(GeminiNanoModel.displayName("gemini-nano:nano-v4-full")).isEqualTo("Gemini Nano 4 Full")
        assertThat(GeminiNanoModel.displayName("gemini-nano:nano-v4-fast")).isEqualTo("Gemini Nano 4 Fast")
        assertThat(GeminiNanoModel.displayName("gemini-nano:nano-v4")).isEqualTo("Gemini Nano 4")
        assertThat(GeminiNanoModel.version("gemini-nano:nano-v4-fast")).isEqualTo(4)
    }

    @Test
    fun `an older nano is never called nano 4`() {
        assertThat(GeminiNanoModel.displayName("gemini-nano:nano-v3")).isEqualTo("Gemini Nano 3")
        assertThat(GeminiNanoModel.displayName("gemini-nano:nano-v2")).isEqualTo("Gemini Nano 2")
        assertThat(GeminiNanoModel.version("gemini-nano:nano-v3")).isEqualTo(3)
    }

    @Test
    fun `an id that establishes no version reads as plain gemini nano`() {
        listOf(
            null,
            "gemini-nano",
            "gemini-nano:v3",
            "gemini-nano:something-else",
            "gemini-nano:not-nano-v4-full",
            "gemini-nano:nano-v4-experimental",
            "gemma-4-e2b-litertlm",
            "nano-v4-full",
        ).forEach { id ->
            assertThat(GeminiNanoModel.displayName(id)).isEqualTo("Gemini Nano")
            assertThat(GeminiNanoModel.version(id)).isNull()
        }
    }

    @Test
    fun `every nano id maps to the nano engine`() {
        listOf("gemini-nano", "gemini-nano:nano-v3", "gemini-nano:nano-v4-full").forEach { id ->
            assertThat(AiEngine.of(RunnerTier.ON_DEVICE_HIGH, id)).isEqualTo(AiEngine.NANO)
        }
    }
}
