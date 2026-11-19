package app.munin.core.routing

/**
 * The language of a piece of text, as routing needs it.
 *
 * [code] is `en`, `ko`, `hi` (Devanagari script), `hi-Latn` (Hindi written in Latin letters, often
 * called Hinglish), `es`, or `und` when the text is empty or in a script Munin doesn't name.
 * [nanoValidated] says whether Gemini Nano is validated for it: English and Korean only.
 */
data class DetectedLanguage(
    val code: String,
    val nanoValidated: Boolean,
) {
    companion object {
        val ENGLISH = DetectedLanguage("en", nanoValidated = true)
        val UNDETERMINED = DetectedLanguage("und", nanoValidated = false)

        fun of(code: String): DetectedLanguage = DetectedLanguage(code, nanoValidated = code in NANO_VALIDATED)

        private val NANO_VALIDATED = setOf("en", "ko")
    }
}

/**
 * Deterministic language detection: the majority script decides, and for Latin script a small stopword
 * vote separates English from Hinglish and Spanish. No model is involved, so the router can run it on
 * every request, on any device, with no network.
 */
object LanguageDetector {
    fun detect(text: String): DetectedLanguage {
        var latin = 0
        var devanagari = 0
        var hangul = 0
        var other = 0
        for (ch in text) {
            if (!ch.isLetter()) continue
            when {
                ch.code in DEVANAGARI -> devanagari++
                ch.code in HANGUL_SYLLABLES || ch.code in HANGUL_JAMO || ch.code in HANGUL_COMPAT -> hangul++
                ch.code <= LATIN_EXTENDED_END -> latin++
                else -> other++
            }
        }
        val total = latin + devanagari + hangul + other
        if (total == 0) return DetectedLanguage.UNDETERMINED
        return when (maxOf(latin, devanagari, hangul, other)) {
            devanagari -> DetectedLanguage.of("hi")
            hangul -> DetectedLanguage.of("ko")
            latin -> latinLanguage(text)
            else -> DetectedLanguage.UNDETERMINED
        }
    }

    private fun latinLanguage(text: String): DetectedLanguage {
        val tokens = WORD.findAll(text.lowercase()).map { it.value }.toList()
        if (tokens.isEmpty()) return DetectedLanguage.ENGLISH
        val hinglish = tokens.count { it in HINGLISH_WORDS }
        val spanish = tokens.count { it in SPANISH_WORDS }
        val best = maxOf(hinglish, spanish)
        val decisive = best >= MIN_HITS && best * PERCENT >= tokens.size * MIN_SHARE_PERCENT
        return when {
            !decisive -> DetectedLanguage.ENGLISH
            hinglish >= spanish -> DetectedLanguage.of("hi-Latn")
            else -> DetectedLanguage.of("es")
        }
    }

    private const val MIN_HITS = 3
    private const val MIN_SHARE_PERCENT = 20
    private const val PERCENT = 100
    private const val LATIN_EXTENDED_END = 0x024F
    private val DEVANAGARI = 0x0900..0x097F
    private val HANGUL_SYLLABLES = 0xAC00..0xD7AF
    private val HANGUL_JAMO = 0x1100..0x11FF
    private val HANGUL_COMPAT = 0x3130..0x318F
    private val WORD = Regex("[\\p{L}]+")

    // Words that are common in romanized Hindi and are not English words, so an English caption that
    // happens to contain one of them still reads as English.
    private val HINGLISH_WORDS =
        setOf(
            "hai", "hain", "ka", "ki", "ke", "ko", "se", "mein", "nahi", "nahin", "kya", "kyun", "kyon",
            "kaise", "aur", "bhi", "yeh", "ye", "woh", "wo", "tha", "thi", "kar", "karo", "karna",
            "karein", "kare", "hoga", "hogi", "raha", "rahi", "rahe", "bahut", "bohot", "accha", "acha",
            "bilkul", "aaj", "abhi", "sab", "apna", "apne", "mera", "meri", "tera", "teri", "hamara",
            "aap", "tum", "hum", "ek", "ghar", "pe", "wala", "wali", "banao", "banaye", "banane", "khana",
            "dal", "roti", "chai", "paani", "jaldi", "aasan", "asaan", "tarika", "dekho", "suno", "chalo",
            "yaar", "bhai", "didi", "matlab", "lekin", "phir", "sirf", "zaroor", "jaise", "waise",
        )

    // Words that are common in Spanish and are not English words.
    private val SPANISH_WORDS =
        setOf(
            "el", "la", "los", "las", "de", "del", "que", "y", "en", "un", "una", "es", "por", "para",
            "con", "se", "su", "sus", "al", "lo", "como", "más", "mas", "pero", "le", "ya", "este",
            "esta", "muy", "receta", "fácil", "facil", "cómo", "cena", "sin", "sobre", "también",
            "porque", "cuando", "hoy", "aquí", "donde", "hacer", "mejor", "tu", "mi", "nuestro", "aceite",
            "arroz", "pollo", "queso", "cocina", "rápido", "rapido", "mira", "sigue", "paso",
        )
}

/**
 * A conservative token estimate for budgeting. Token counts differ between models, so this is not a
 * count; it errs high: four Latin characters per token, two and a half for other scripts.
 */
object TokenEstimator {
    fun estimate(text: String): Int {
        var latin = 0
        var other = 0
        for (ch in text) {
            if (ch.code <= LATIN_EXTENDED_END) latin++ else other++
        }
        val hundredths = latin * HUNDREDTHS_PER_LATIN_CHAR + other * HUNDREDTHS_PER_OTHER_CHAR
        return (hundredths + HUNDREDTHS - 1) / HUNDREDTHS
    }

    private const val LATIN_EXTENDED_END = 0x024F
    private const val HUNDREDTHS = 100

    // A quarter of a token per Latin character and two fifths per character of other scripts, kept in
    // hundredths of a token so the sum stays an integer.
    private const val HUNDREDTHS_PER_LATIN_CHAR = 25
    private const val HUNDREDTHS_PER_OTHER_CHAR = 40
}
