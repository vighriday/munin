package app.munin.feature.reflection

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.MemoryId
import app.munin.core.routing.AiEngine
import app.munin.core.ui.theme.MuninTheme
import app.munin.feature.reflection.challenge.ChallengeContent
import app.munin.feature.reflection.challenge.ChallengeUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the Recall Challenge in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class ReflectionScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(false)
        compose.setContent { MuninTheme(darkTheme = dark) { content() } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_dark.png")
    }

    private val question =
        QuizQuestion(
            prompt = "Which cheese did the ten-minute pasta reel finish with?",
            options = listOf("Parmesan", "Pecorino", "Feta"),
            correctIndex = 1,
            sourceMemoryId = MemoryId("m1"),
            phrasedBy = AiEngine.GEMMA,
            phrasedByModel = "gemma-4-e2b",
        )

    @Test
    fun challengeAnswered() =
        shoot("challenge") {
            ChallengeContent(
                state =
                    ChallengeUiState(
                        loading = false,
                        questions = listOf(question, question, question, question, question),
                        currentIndex = 1,
                        answers = mapOf(0 to 1, 1 to 0),
                        score = 1,
                    ),
                onAnswer = {},
                onNext = {},
                onOpenSource = {},
            )
        }
}
