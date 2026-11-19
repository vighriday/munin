package app.munin.core.routing

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LanguageDetectorTest {
    @Test
    fun `Devanagari text is Hindi and not validated for Gemini Nano`() {
        val detected = LanguageDetector.detect("दाल मखनी बनाने का आसान तरीका")

        assertThat(detected).isEqualTo(DetectedLanguage("hi", nanoValidated = false))
    }

    @Test
    fun `romanized Hindi is recognised`() {
        assertThat(LanguageDetector.detect("ghar pe banao ye dal makhani bilkul aasan hai").code).isEqualTo("hi-Latn")
    }

    @Test
    fun `Spanish is recognised`() {
        assertThat(LanguageDetector.detect("receta fácil de arroz con pollo para la cena").code).isEqualTo("es")
    }

    @Test
    fun `English is validated for Gemini Nano`() {
        assertThat(LanguageDetector.detect("the easiest weeknight pasta")).isEqualTo(DetectedLanguage.ENGLISH)
    }

    @Test
    fun `an English caption with one Hindi word stays English`() {
        assertThat(LanguageDetector.detect("my favourite chai spot in the city, open late").code).isEqualTo("en")
    }

    @Test
    fun `Korean is validated for Gemini Nano`() {
        assertThat(LanguageDetector.detect("오늘의 간단한 저녁 요리")).isEqualTo(DetectedLanguage("ko", nanoValidated = true))
    }

    @Test
    fun `the majority script decides mixed text`() {
        assertThat(LanguageDetector.detect("Recipe: दाल मखनी बनाने का आसान तरीका").code).isEqualTo("hi")
    }

    @Test
    fun `empty and letterless text is undetermined`() {
        assertThat(LanguageDetector.detect("")).isEqualTo(DetectedLanguage.UNDETERMINED)
        assertThat(LanguageDetector.detect("123 !!! 🙂")).isEqualTo(DetectedLanguage.UNDETERMINED)
    }

    @Test
    fun `scripts Munin does not name are undetermined`() {
        assertThat(LanguageDetector.detect("рецепт простого ужина").code).isEqualTo("und")
    }
}

class TokenEstimatorTest {
    @Test
    fun `four Latin characters make a token`() {
        assertThat(TokenEstimator.estimate("a".repeat(400))).isEqualTo(100)
    }

    @Test
    fun `two and a half characters of other scripts make a token`() {
        assertThat(TokenEstimator.estimate("द".repeat(250))).isEqualTo(100)
    }

    @Test
    fun `partial tokens round up and empty text is free`() {
        assertThat(TokenEstimator.estimate("abc")).isEqualTo(1)
        assertThat(TokenEstimator.estimate("")).isEqualTo(0)
    }
}
