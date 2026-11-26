package app.munin.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Every AI call goes through hybrid inference, so the privacy router, Firebase AI Logic and the ledger see
 * it. The one exception is Gemma itself: the engine Munin registers in Firebase AI Logic's on-device slot
 * generates text with `LlmService`. This fails if any other production source calls `LlmService.generate`,
 * apart from the service's own rungs, which implement it.
 */
class NoDirectModelCallsTest {
    @Test
    fun `only the Gemma slot engine calls LlmService generate`() {
        val root = repositoryRoot()
        val sources =
            root
                .listFiles()
                .orEmpty()
                .map { File(it, "src/main") }
                .filter { it.isDirectory }
                .flatMap { main -> main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        val callers =
            sources
                .filter { file ->
                    val text = file.readText()
                    "LlmService" in text && GENERATE_CALL.containsMatchIn(text) && !IMPLEMENTS.containsMatchIn(text)
                }.map { it.relativeTo(root).invariantSeparatorsPath }

        assertThat(sources.size).isGreaterThan(MIN_SOURCES)
        assertThat(callers).containsExactly(GEMMA_SLOT_ENGINE)
    }

    private fun repositoryRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }

    private companion object {
        const val GEMMA_SLOT_ENGINE = "core-ai/src/main/kotlin/app/munin/core/ai/ondevice/GemmaSlotEngine.kt"
        const val MIN_SOURCES = 100
        val GENERATE_CALL = Regex("\\.generate\\(")

        /**
         * A rung of the service itself, such as the ladder, which hands a request to the next rung. A
         * supertype list has a space before its colon, unlike a parameter or a return type.
         */
        val IMPLEMENTS = Regex("(?:\\)|(?:class|object)\\s+\\w+)\\s+:\\s*LlmService\\b")
    }
}
