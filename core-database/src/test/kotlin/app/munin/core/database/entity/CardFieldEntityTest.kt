package app.munin.core.database.entity

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CardFieldEntityTest {
    @Test
    fun `card field carries kind, key, value and confidence`() {
        val f =
            CardFieldEntity(
                id = "f1",
                memoryObjectId = "mem1",
                cardKind = "RECIPE",
                fieldKey = "ingredient",
                valueText = "2 eggs",
                valueNum = null,
                listIndex = 0,
                provConfidence = 0.9,
                provModality = "CAPTION",
                provModelId = null,
                provExtractorVersion = "tier1@1",
                provSignalState = "OK",
                provCapturedAt = 100L,
            )
        assertThat(f.cardKind).isEqualTo("RECIPE")
        assertThat(f.fieldKey).isEqualTo("ingredient")
        assertThat(f.valueText).isEqualTo("2 eggs")
        assertThat(f.provConfidence).isEqualTo(0.9)
    }
}
