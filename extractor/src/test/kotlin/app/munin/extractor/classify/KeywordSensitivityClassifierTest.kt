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

    @Test
    fun `Hindi health text is classified HEALTH`() {
        assertThat(classifier.classify("मुझे शुगर की बीमारी है, ये डाइट फॉलो करें"))
            .isEqualTo(SensitivityCategory.HEALTH)
    }

    @Test
    fun `Hinglish loan text is classified FINANCIAL`() {
        assertThat(classifier.classify("loan ki EMI kaise kam karein")).isEqualTo(SensitivityCategory.FINANCIAL)
    }

    @Test
    fun `Hinglish text about a child is classified MINOR`() {
        assertThat(classifier.classify("mera beta pehli baar school gaya")).isEqualTo(SensitivityCategory.MINOR)
    }

    @Test
    fun `Spanish health text is classified HEALTH`() {
        assertThat(classifier.classify("tratamiento para la diabetes")).isEqualTo(SensitivityCategory.HEALTH)
    }

    @Test
    fun `Spanish matches with or without accents`() {
        assertThat(classifier.classify("diagnostico de ansiedad")).isEqualTo(SensitivityCategory.HEALTH)
        assertThat(classifier.classify("guarda mi contraseña aquí")).isEqualTo(SensitivityCategory.PERSONAL)
        assertThat(classifier.classify("guarda mi contrasena aqui")).isEqualTo(SensitivityCategory.PERSONAL)
    }

    @Test
    fun `benign Hindi, Hinglish and Spanish recipes are NONE`() {
        assertThat(classifier.classify("दाल मखनी बनाने का आसान तरीका")).isEqualTo(SensitivityCategory.NONE)
        assertThat(classifier.classify("ghar pe banao ye dal makhani bilkul aasan hai"))
            .isEqualTo(SensitivityCategory.NONE)
        assertThat(classifier.classify("receta fácil de arroz con pollo para la cena"))
            .isEqualTo(SensitivityCategory.NONE)
    }

    @Test
    fun `a Hindi signal inside a longer word does not match`() {
        // "लोन" (loan) begins "लोनावला" (Lonavala, a town); the vowel sign after it is a mark, not a boundary.
        assertThat(classifier.classify("लोनावला की बारिश में सैर")).isEqualTo(SensitivityCategory.NONE)
    }

    @Test
    fun `it covers English, Hindi, Hinglish and Spanish only`() {
        assertThat(listOf("en", "hi", "hi-Latn", "es").all(classifier::covers)).isTrue()
        assertThat(classifier.covers("ko")).isFalse()
        assertThat(classifier.covers("und")).isFalse()
    }

    @Test
    fun `a classifier covers no language unless it says so`() {
        val lambdaClassifier = SensitivityClassifier { SensitivityCategory.NONE }
        assertThat(lambdaClassifier.covers("en")).isFalse()
    }
}
