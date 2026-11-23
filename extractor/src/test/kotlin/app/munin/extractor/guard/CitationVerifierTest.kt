package app.munin.extractor.guard

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CitationVerifierTest {
    private val evidence = "Make this easy dal tadka at home with cumin, garlic and ghee. Ready in 20 minutes!"

    @Test
    fun `substring match is grounded`() {
        assertThat(CitationVerifier.isGrounded("spaghetti", "add the spaghetti and boil")).isTrue()
        assertThat(CitationVerifier.isGrounded("Blue Widget Deluxe", "the blue widget deluxe costs money")).isTrue()
    }

    @Test
    fun `punctuation and case are ignored`() {
        assertThat(CitationVerifier.isGrounded("$9.99!", "it costs 9 99 dollars")).isTrue()
    }

    @Test
    fun `fabricated value is not grounded`() {
        assertThat(CitationVerifier.isGrounded("teleportation device", "add spaghetti and boil water")).isFalse()
    }

    @Test
    fun `blank value is not grounded`() {
        assertThat(CitationVerifier.isGrounded("   ", "anything at all")).isFalse()
    }

    // --- Any script ------------------------------------------------------------------------------------

    @Test
    fun `devanagari is read as words, vowel signs included`() {
        assertThat(CitationVerifier.isGrounded("दाल तड़का", "आज घर पर दाल तड़का बनाओ")).isTrue()
        assertThat(CitationVerifier.isGrounded("पनीर टिक्का", "आज घर पर दाल तड़का बनाओ")).isFalse()
    }

    @Test
    fun `hangul and accented latin are read as words`() {
        assertThat(CitationVerifier.isGrounded("김치찌개", "오늘의 간단한 김치찌개 레시피")).isTrue()
        assertThat(CitationVerifier.isGrounded("jalapeño", "añade un jalapeño picado")).isTrue()
    }

    @Test
    fun `a match must be whole words`() {
        assertThat(CitationVerifier.isGrounded("cat", "concatenate the strings")).isFalse()
    }

    @Test
    fun `digits of any script are the same number`() {
        assertThat(CitationVerifier.isGrounded("५ कप", "5 कप दाल")).isTrue()
        assertThat(CitationVerifier.isTranslationGrounded("5 cups of dal", "५ कप दाल")).isTrue()
    }

    // --- Values ----------------------------------------------------------------------------------------

    @Test
    fun `a value with a changed number is not grounded, however many words match`() {
        assertThat(CitationVerifier.isGrounded("3 cups flour sugar", "2 cups flour sugar")).isFalse()
    }

    @Test
    fun `a price is grounded by its number, however it is grouped`() {
        assertThat(CitationVerifier.isGrounded("₹1,500", "it costs 1500 rupees")).isTrue()
        assertThat(CitationVerifier.isGrounded("₹1,50,000", "it costs 150000 rupees")).isTrue()
        assertThat(CitationVerifier.isGrounded("₹2,500", "it costs 1500 rupees")).isFalse()
    }

    @Test
    fun `a decimal keeps its value`() {
        assertThat(CitationVerifier.isGrounded("2.50 kg rice", "buy 2.5 kg of rice")).isTrue()
        assertThat(CitationVerifier.isGrounded("2,5 kg rice", "buy 2.5 kg of rice")).isTrue()
        assertThat(CitationVerifier.isGrounded("25 kg rice", "buy 2.5 kg of rice")).isFalse()
    }

    @Test
    fun `a value still needs most of its words`() {
        assertThat(CitationVerifier.isGrounded("garlic cumin butter paneer naan", evidence)).isFalse()
        assertThat(CitationVerifier.isGrounded("garlic, cumin and ghee", evidence)).isTrue()
    }

    // --- Summaries -------------------------------------------------------------------------------------

    @Test
    fun `an abstractive summary with a third of its words in the evidence is grounded`() {
        val summary = "A simple lentil dish flavoured with garlic, ready in 20 minutes."

        assertThat(CitationVerifier.isSummaryGrounded(summary, evidence)).isTrue()
        // The field rule, which is stricter, would have rejected it.
        assertThat(CitationVerifier.isGrounded(summary, evidence)).isFalse()
    }

    @Test
    fun `a summary with too few words from the evidence is not grounded`() {
        val summary = "Beautiful sunsets over distant mountain ranges with some garlic."

        assertThat(CitationVerifier.isSummaryGrounded(summary, evidence)).isFalse()
    }

    @Test
    fun `a summary with an invented number is not grounded`() {
        val summary = "An easy dal tadka with garlic and ghee, ready in 45 minutes."

        assertThat(CitationVerifier.isSummaryGrounded(summary, evidence)).isFalse()
    }

    @Test
    fun `a summary with an invented name is not grounded`() {
        assertThat(CitationVerifier.isSummaryGrounded("An easy dal tadka from Priya with garlic.", evidence)).isFalse()
        assertThat(CitationVerifier.isSummaryGrounded("Chef Priya makes dal tadka with garlic.", evidence)).isFalse()
    }

    @Test
    fun `a capital that only opens a sentence is not a name`() {
        val summary = "Garlic and ghee finish the dal. Serve the tadka in 20 minutes."

        assertThat(CitationVerifier.isSummaryGrounded(summary, evidence)).isTrue()
    }

    @Test
    fun `a real name in the evidence passes`() {
        val source = "Priya shows her dal tadka with garlic in Delhi"

        assertThat(CitationVerifier.isSummaryGrounded("A dal tadka from Priya, made in Delhi.", source)).isTrue()
    }

    @Test
    fun `a summary with an invented quote is not grounded`() {
        val summary = "An easy dal tadka with garlic, called \"royal tadka\" at home."

        assertThat(CitationVerifier.isSummaryGrounded(summary, evidence)).isFalse()
    }

    @Test
    fun `a quote from the evidence passes, in any quote marks`() {
        assertThat(CitationVerifier.isSummaryGrounded("A dal called \"easy dal\" with garlic.", evidence)).isTrue()
        assertThat(CitationVerifier.isSummaryGrounded("A dal called “easy dal” with garlic.", evidence)).isTrue()
        assertThat(CitationVerifier.isSummaryGrounded("A dal called “royal dal” with garlic.", evidence)).isFalse()
    }

    @Test
    fun `an english summary of a hindi caption is held to numbers and names`() {
        val caption = "दो कप दाल और 5 लहसुन से आसान तड़का बनाओ"

        assertThat(CitationVerifier.isSummaryGrounded("An easy tadka with 2 cups of dal and 5 garlic.", caption))
            .isTrue()
        assertThat(CitationVerifier.isSummaryGrounded("An easy tadka with 9 cups of dal.", caption)).isFalse()
    }

    // --- Translations ----------------------------------------------------------------------------------

    @Test
    fun `a translation that keeps the numbers is grounded with no word overlap`() {
        assertThat(CitationVerifier.isTranslationGrounded("Add 5 cloves of garlic", "5 लहसुन डालें")).isTrue()
    }

    @Test
    fun `a lost number fails a translation`() {
        assertThat(CitationVerifier.isTranslationGrounded("Cups of dal", "3 कप दाल")).isFalse()
    }

    @Test
    fun `an invented number fails a translation`() {
        assertThat(CitationVerifier.isTranslationGrounded("Make 5 cups of dal", "दाल बनाओ")).isFalse()
    }

    @Test
    fun `a number the caption wrote as a word is preserved`() {
        assertThat(CitationVerifier.isTranslationGrounded("Add 2 cups of dal", "दो कप दाल डालें")).isTrue()
        assertThat(CitationVerifier.isTranslationGrounded("Add 3 eggs", "Añade tres huevos")).isTrue()
        assertThat(CitationVerifier.isTranslationGrounded("Add 4 eggs", "Añade tres huevos")).isFalse()
    }

    @Test
    fun `names are checked when both sides share a script`() {
        val source = "Receta de Juan en Madrid con 2 huevos"

        assertThat(CitationVerifier.isTranslationGrounded("Juan's recipe in Madrid with 2 eggs", source)).isTrue()
        assertThat(CitationVerifier.isTranslationGrounded("Juan's recipe in Barcelona with 2 eggs", source)).isFalse()
    }

    @Test
    fun `a name can't be compared across scripts`() {
        assertThat(CitationVerifier.isTranslationGrounded("Best dal in Delhi", "दिल्ली की सबसे अच्छी दाल")).isTrue()
    }

    // --- Confidence ------------------------------------------------------------------------------------

    @Test
    fun `a verbatim value scores in the high band`() {
        assertThat(CitationVerifier.confidence("easy dal tadka", evidence, GroundingKind.VALUE)).isEqualTo(0.90f)
        assertThat(CitationVerifier.confidence("easy dal tadka", evidence, GroundingKind.SUMMARY)).isEqualTo(0.90f)
    }

    @Test
    fun `any other grounded output scores 0_75`() {
        assertThat(CitationVerifier.confidence("garlic, cumin and ghee", evidence, GroundingKind.VALUE))
            .isEqualTo(0.75f)
        assertThat(
            CitationVerifier.confidence(
                "A simple lentil dish flavoured with garlic, ready in 20 minutes.",
                evidence,
                GroundingKind.SUMMARY,
            ),
        ).isEqualTo(0.75f)
        assertThat(CitationVerifier.confidence("Add 5 cloves", "5 लहसुन", GroundingKind.TRANSLATION)).isEqualTo(0.75f)
    }

    @Test
    fun `an ungrounded output has no confidence`() {
        assertThat(CitationVerifier.confidence("teleportation device", evidence, GroundingKind.VALUE)).isNull()
        assertThat(CitationVerifier.confidence("", evidence, GroundingKind.SUMMARY)).isNull()
    }
}
