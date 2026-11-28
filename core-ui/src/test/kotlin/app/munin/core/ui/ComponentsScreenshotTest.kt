package app.munin.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.Asserted
import app.munin.core.model.Card
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.CardTranslation
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.ui.component.AiOutputSource
import app.munin.core.ui.component.DangerButton
import app.munin.core.ui.component.KnowledgeCard
import app.munin.core.ui.component.Panel
import app.munin.core.ui.component.PanelTone
import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.component.ProvenanceChip
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.SectionHeading
import app.munin.core.ui.component.Tag
import app.munin.core.ui.component.TranslateOffer
import app.munin.core.ui.theme.MuninTheme
import app.munin.core.ui.theme.MuninType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** Renders the shared components in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1400dp-hdpi")
class ComponentsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun components() {
        var dark by mutableStateOf(false)
        compose.setContent {
            MuninTheme(darkTheme = dark) {
                Surface(color = MuninTheme.colors.canvas, modifier = Modifier.fillMaxSize()) { Specimen() }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/components_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/components_dark.png")
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Specimen() {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Your scroll, remembered", style = MaterialTheme.typography.displaySmall)
            Text("Section title", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Body text in Plus Jakarta Sans, the way a paragraph reads on every screen.",
                style = MaterialTheme.typography.bodyLarge,
                color = MuninTheme.colors.inkSoft,
            )
            Text("sha256 3f9a 22c1 · 1.2 MB", style = MuninType.code, color = MuninTheme.colors.inkSoft)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProvenanceChip(AiOutputSource(AiEngine.GEMMA, modelId = "gemma-4-e2b"))
                ProvenanceChip(AiOutputSource(AiEngine.CLOUD, sentOrigin = DataOrigin.CREATOR_TEXT))
                ProvenanceChip(AiOutputSource(AiEngine.RULES))
                Tag("Recipe")
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PrimaryButton(onClick = {}) { Text("Save") }
                SecondaryButton(onClick = {}) { Text("Later") }
                DangerButton(onClick = {}) { Text("Erase") }
                PrimaryButton(onClick = {}, enabled = false) { Text("Busy") }
            }
            Panel(tone = PanelTone.LEFT) { Text("A notice about data that left this device.") }
            Panel(tone = PanelTone.DANGER) { Text("Something went wrong.") }
            SectionHeading("A card")
            KnowledgeCard(
                card = card,
                onOpenSource = {},
                onRejectValue = { _, _ -> },
                translate = null,
            )
            KnowledgeCard(
                card = card.copy(translation = null, title = null),
                onOpenSource = {},
                translate = TranslateOffer(translating = false, unavailable = true, onTranslate = {}),
            )
        }
    }

    private fun asserted(
        value: String,
        confidence: Float,
        tier: RunnerTier = RunnerTier.ON_DEVICE_HIGH,
    ) = Asserted(
        value = value,
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        provenance =
            Provenance(
                modality = Modality.CAPTION,
                modelId = if (tier == RunnerTier.CLOUD_OPTIN) "gemini-2.5-flash" else "gemma-4-e2b",
                runnerTier = tier,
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
                    CardField("ingredients", listOf(asserted("spaghetti", 0.95f), asserted("garlic", 0.6f))),
                    CardField("steps", listOf(asserted("Boil the pasta", 0.9f), asserted("Add chilli", 0.3f))),
                ),
            translation =
                CardTranslation(
                    english = asserted("Ten-minute pasta with garlic butter", 0.9f, RunnerTier.CLOUD_OPTIN),
                    sourceLanguage = "hi",
                    original = "दस मिनट में लहसुन मक्खन पास्ता",
                ),
        )
}
