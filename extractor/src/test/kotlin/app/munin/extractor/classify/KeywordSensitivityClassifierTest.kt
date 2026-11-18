package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class KeywordSensitivityClassifierTest {
    private val classifier = KeywordSensitivityClassifier()

    @Test
    fun `health text is classified HEALTH`() {
        assertThat(classifier.classify("my doctor changed my blood pressure medication"))
            .isEqualTo(SensitivityCategory.HEALTH)
    }

    @Test
    fun `financial text is classified FINANCIAL`() {
        assertThat(classifier.classify("here's how I set up my crypto wallet seed phrase"))
            .isEqualTo(SensitivityCategory.FINANCIAL)
    }

    @Test
    fun `explicit text is classified SEXUAL`() {
        assertThat(classifier.classify("nsfw content, link in bio")).isEqualTo(SensitivityCategory.SEXUAL)
    }

    @Test
    fun `minor-indicating text is classified MINOR`() {
        assertThat(classifier.classify("my daughter's first day of kindergarten")).isEqualTo(SensitivityCategory.MINOR)
    }

    @Test
    fun `benign text is NONE`() {
        assertThat(classifier.classify("creamy cacio e pepe pasta recipe")).isEqualTo(SensitivityCategory.NONE)
    }

    @Test
    fun `blank text is NONE`() {
        assertThat(classifier.classify("   ")).isEqualTo(SensitivityCategory.NONE)
    }

    @Test
    fun `highest severity wins when multiple categories match`() {
        // Mentions both a bank account (FINANCIAL) and a child (MINOR) → MINOR is higher severity.
        assertThat(classifier.classify("saving into my bank account for my child"))
            .isEqualTo(SensitivityCategory.MINOR)
    }
}
