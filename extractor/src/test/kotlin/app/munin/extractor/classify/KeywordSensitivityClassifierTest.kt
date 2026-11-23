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
        assertThat(lambdaClassifier.reads("the text", "en")).isFalse()
    }

    @Test
    fun `english counts as read only with english words in it`() {
        assertThat(classifier.reads("This is the dal that you can make at home", "en")).isTrue()
        // The language detector calls any Latin text English, so these must not pass as screened.
        assertThat(classifier.reads("Ich habe Krebs, was soll ich essen?", "en")).isFalse()
        assertThat(classifier.reads("Je vis seule depuis deux ans, voici mon quotidien", "en")).isFalse()
    }

    @Test
    fun `one english word in a long foreign sentence doesn't vouch for it`() {
        val mostlyGerman = "the Ich habe seit zwei Jahren eine schwere Krankheit und weiss nicht weiter"

        assertThat(classifier.reads(mostlyGerman, "en")).isFalse()
    }

    @Test
    fun `hindi, hinglish and spanish are read from their detected language`() {
        assertThat(classifier.reads("आज दाल बनाओ", "hi")).isTrue()
        assertThat(classifier.reads("aaj ghar pe dal banao", "hi-Latn")).isTrue()
        assertThat(classifier.reads("una receta fácil de pollo", "es")).isTrue()
    }

    @Test
    fun `a language outside the lexicons is never read`() {
        assertThat(classifier.reads("오늘의 간단한 김치찌개", "ko")).isFalse()
        assertThat(classifier.reads("something", "und")).isFalse()
    }
}
