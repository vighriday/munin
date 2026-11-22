package app.munin.core.ui.component

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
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
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.ReasonCode
import app.munin.core.ui.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/** The chip names what ran, and a tap explains what was sent and why it ran there. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProvenanceChipTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun chip(source: AiOutputSource) {
        compose.setContent { MaterialTheme { ProvenanceChip(source) } }
    }

    private fun text(id: Int) = context.getString(id)

    @Test
    fun `the chip names the engine and where it ran`() {
        chip(AiOutputSource(AiEngine.GEMMA, modelId = "gemma-4-e2b-litertlm"))

        compose.onNodeWithText(text(R.string.ai_source_gemma_4)).assertIsDisplayed()
    }

    @Test
    fun `screen readers hear it as a button that explains itself`() {
        chip(AiOutputSource(AiEngine.RULES))

        val description = context.getString(R.string.ai_source_open, text(R.string.ai_source_rules))
        compose
            .onNodeWithContentDescription(description)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun `a tap on an on-device chip says nothing was sent and why`() {
        chip(AiOutputSource(AiEngine.NANO, reasons = listOf(ReasonCode.STAYED_PRIVATE_DATA)))

        compose.onNodeWithText(text(R.string.ai_source_nano)).performClick()

        compose.onNodeWithText(text(R.string.ai_source_summary_on_device)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.reason_stayed_private_data)).assertIsDisplayed()
    }

    @Test
    fun `a tap on a cloud chip says what the cloud received`() {
        chip(
            AiOutputSource(
                AiEngine.CLOUD,
                sentOrigin = DataOrigin.USER_AGGREGATE,
                reasons = listOf(ReasonCode.CLOUD_MINIMIZED_BOOST),
            ),
        )

        compose.onNodeWithText(text(R.string.ai_source_cloud_totals)).performClick()

        compose.onNodeWithText(text(R.string.ai_source_summary_cloud_totals)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.reason_cloud_minimized_boost)).assertIsDisplayed()
    }

    @Test
    fun `the rules say no model was used`() {
        chip(AiOutputSource(AiEngine.RULES))

        compose.onNodeWithText(text(R.string.ai_source_rules)).performClick()

        compose.onNodeWithText(text(R.string.ai_source_summary_rules)).assertIsDisplayed()
    }

    @Test
    fun `closing the explanation returns to the chip`() {
        chip(AiOutputSource(AiEngine.RULES))
        compose.onNodeWithText(text(R.string.ai_source_rules)).performClick()

        compose.onNodeWithText(text(R.string.ai_source_close)).performClick()

        compose.onNodeWithText(text(R.string.ai_source_summary_rules)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ai_source_rules)).assertIsDisplayed()
    }

    @Test
    fun `a knowledge card shows who made it`() {
        val card =
            Card(
                memoryId = MemoryId("memory-1"),
                kind = CardKind.RECIPE,
                title = null,
                fields =
                    listOf(
                        CardField(
                            key = "ingredient",
                            values =
                                listOf(
                                    Asserted(
                                        value = "pasta",
                                        confidence = Confidence(0.9f),
                                        signalState = SignalState.OK,
                                        provenance =
                                            Provenance(
                                                modality = Modality.CAPTION,
                                                modelId = "gemma-4-e2b-litertlm",
                                                runnerTier = RunnerTier.ON_DEVICE_HIGH,
                                                evidenceSpan = null,
                                                extractorVersion = "v1",
                                                capturedAt = Instant.EPOCH,
                                            ),
                                    ),
                                ),
                        ),
                    ),
            )

        compose.setContent { MaterialTheme { KnowledgeCard(card, onOpenSource = {}) } }

        compose.onNodeWithText(text(R.string.ai_source_gemma_4)).assertIsDisplayed()
    }
}
