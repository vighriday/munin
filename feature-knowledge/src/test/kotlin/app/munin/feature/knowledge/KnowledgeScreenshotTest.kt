package app.munin.feature.knowledge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.Asserted
import app.munin.core.model.Card
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.ui.theme.MuninTheme
import app.munin.feature.knowledge.card.CardContent
import app.munin.feature.knowledge.card.CardUiState
import app.munin.feature.knowledge.index.KnowledgeIndexContent
import app.munin.feature.knowledge.index.KnowledgeIndexUiState
import app.munin.vault.Suggestion
import app.munin.vault.SuggestionKind
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** Renders the card list and card detail in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class KnowledgeScreenshotTest {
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

    @Test
    fun cardDetail() =
        shoot("card") {
            CardContent(
                state = CardUiState(loading = false, card = card, translatableLanguage = "hi", rejectedCount = 1),
                onOpenSource = {},
            )
        }

    @Test
    fun cardLoadFailed() =
        shoot("card_failed") { CardContent(state = CardUiState(loading = false, loadFailed = true), onOpenSource = {}) }

    @Test
    fun cardsIndex() =
        shoot("cards") {
            KnowledgeIndexContent(
                state =
                    KnowledgeIndexUiState(
                        loading = false,
                        creators = listOf("@pastaqueen", "@runcoach", "@lisbonlocal", "@deskfix"),
                        topics = listOf("Recipes", "Running form", "Lisbon", "Posture"),
                        suggestions =
                            listOf(
                                Suggestion(
                                    kind = SuggestionKind.REWATCHED_CREATOR,
                                    text = "You keep coming back to @pastaqueen. Open their page?",
                                    actionRoute = "creator/pastaqueen",
                                ),
                            ),
                    ),
                onOpenCreator = {},
                onOpenTopic = {},
                onOpenRoute = {},
                onDismissSuggestion = {},
            )
        }

    private fun asserted(
        value: String,
        confidence: Float,
    ) = Asserted(
        value = value,
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        provenance =
            Provenance(
                modality = Modality.CAPTION,
                modelId = "gemma-4-e2b",
                runnerTier = RunnerTier.ON_DEVICE_HIGH,
                evidenceSpan = null,
                extractorVersion = "v1",
                capturedAt = Instant.EPOCH,
            ),
    )

    private val card =
        Card(
            memoryId = MemoryId("memory-1"),
            kind = CardKind.RECIPE,
            title = "Garlic butter pasta in ten minutes",
            fields =
                listOf(
                    CardField(
                        "ingredients",
                        listOf(asserted("spaghetti", 0.95f), asserted("garlic", 0.95f), asserted("butter", 0.6f)),
                    ),
                    CardField(
                        "steps",
                        listOf(asserted("Boil the pasta for eight minutes", 0.9f), asserted("Add chilli", 0.3f)),
                    ),
                ),
        )
}
