package app.munin.feature.recall

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SourceApp
import app.munin.core.ui.theme.MuninTheme
import app.munin.vault.RankedMemory
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** Renders Recall with results in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class RecallScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun hit(
        id: String,
        creator: String,
        why: List<String>,
    ) = RankedMemory(
        memory =
            MemoryObject(
                id = MemoryId(id),
                sourceApp = SourceApp.INSTAGRAM_REELS,
                capturedAt = Instant.parse("2026-08-18T00:00:00Z"),
                creator = CreatorRef(CreatorId.new(), creator),
            ),
        score = 1f,
        why = why,
    )

    @Test
    fun recall() {
        var dark by mutableStateOf(false)
        val state =
            RecallUiState(
                query = "pasta",
                status = RecallUiState.Status.Results,
                results =
                    listOf(
                        hit("m1", "@pastaqueen", listOf("about pasta", "creator you rewatch")),
                        hit("m2", "@nonna.cooks", listOf("about garlic butter")),
                        hit("m3", "@weeknightdinners", listOf("about quick dinners")),
                    ),
            )
        compose.setContent { MuninTheme(darkTheme = dark) { RecallContent(state = state, onQueryChange = {}) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/recall_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/recall_dark.png")
    }
}
