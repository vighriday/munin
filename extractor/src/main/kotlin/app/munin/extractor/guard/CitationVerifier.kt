package app.munin.extractor.guard

import app.munin.core.routing.LanguageDetector
import java.text.Normalizer
import java.util.Locale

/** What kind of output is being checked against its evidence. */
enum class GroundingKind {
    /** A field value, such as an ingredient or a price. */
    VALUE,

    /** An abstractive summary in the evidence's language. */
    SUMMARY,

    /** The evidence, in another language. */
    TRANSLATION,
}

/**
 * Decides whether an output is **grounded** in the source evidence: the substrate of the hallucination
 * guard. It reads letters and digits in any script. When in doubt, not grounded.
 *
 * - Found verbatim, an output is grounded at [VERBATIM_CONFIDENCE].
 * - A field value needs its numbers and names in the evidence, and most of its words.
 * - A summary needs every number, capitalized name and quoted string in the evidence, and at least 30% of
 *   its content words. A summary written in another language than the evidence is held to the translation
 *   rule, because the words of two languages can't overlap.
 * - A translation needs its numbers and names preserved, and nothing more.
 *
 * Anything but a verbatim match scores [GROUNDED_CONFIDENCE].
 */
object CitationVerifier {
    const val VERBATIM_CONFIDENCE = 0.90f
    const val GROUNDED_CONFIDENCE = 0.75f

    private const val MIN_VALUE_OVERLAP = 0.6
    private const val MIN_SUMMARY_OVERLAP = 0.3
    private const val MIN_TOKEN_LENGTH = 2
    private const val THOUSANDS_GROUP = 3
    private const val HALF = 0.5

    private val NOT_A_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val NUMBER = Regex("\\p{Nd}+(?:[.,]\\p{Nd}+)*")
    private val QUOTED = Regex("[\"“„«‘]([^\"”»’]{1,200})[\"”»’]")
    private val SENTENCE_END = Regex("[.!?।…:;\\n]")

    /** Whether a field value is grounded in [sourceText]. */
    fun isGrounded(
        value: String,
        sourceText: String,
    ): Boolean = confidence(value, sourceText, GroundingKind.VALUE) != null

    /** Whether a summary is grounded in [evidence]. */
    fun isSummaryGrounded(
        summary: String,
        evidence: String,
    ): Boolean = confidence(summary, evidence, GroundingKind.SUMMARY) != null

    /** Whether a translation preserves the numbers and names of [source]. */
    fun isTranslationGrounded(
        translation: String,
        source: String,
    ): Boolean = confidence(translation, source, GroundingKind.TRANSLATION) != null

    /** The confidence [output] earns against [evidence], or null if it isn't grounded. */
    fun confidence(
        output: String,
        evidence: String,
        kind: GroundingKind,
    ): Float? {
        val normalizedOutput = normalize(output)
        if (normalizedOutput.isEmpty()) return null
        val normalizedEvidence = normalize(evidence)
        if (" $normalizedEvidence ".contains(" $normalizedOutput ")) return VERBATIM_CONFIDENCE
        val evidenceWords = normalizedEvidence.split(' ').toSet()
        val grounded =
            when (kind) {
                GroundingKind.VALUE -> isValue(output, normalizedOutput, evidence, evidenceWords)
                GroundingKind.SUMMARY -> isSummary(output, normalizedOutput, evidence, evidenceWords)
                GroundingKind.TRANSLATION -> isTranslation(output, evidence, evidenceWords)
            }
        return if (grounded) GROUNDED_CONFIDENCE else null
    }

    /** A value that is only a number, such as a price, is grounded by that number alone. */
    private fun isValue(
        value: String,
        normalizedValue: String,
        evidence: String,
        evidenceWords: Set<String>,
    ): Boolean {
        if (!entitiesPresent(value, evidence, evidenceWords)) return false
        val onlyNumbers = normalizedValue.split(' ').none { it.isContentWord() } && numbers(value).isNotEmpty()
        return onlyNumbers || overlap(normalizedValue, evidenceWords) >= MIN_VALUE_OVERLAP
    }

    private fun isSummary(
        summary: String,
        normalizedSummary: String,
        evidence: String,
        evidenceWords: Set<String>,
    ): Boolean {
        if (LanguageDetector.detect(summary).code != LanguageDetector.detect(evidence).code) {
            return isTranslation(summary, evidence, evidenceWords)
        }
        val normalizedEvidence = " ${normalize(evidence)} "
        val quotesPresent = quotedStrings(summary).all { " $it " in normalizedEvidence }
        return quotesPresent &&
            entitiesPresent(summary, evidence, evidenceWords) &&
            overlap(normalizedSummary, evidenceWords) >= MIN_SUMMARY_OVERLAP
    }

    /**
     * Numbers must match in both directions: none lost and none invented. A name can only be looked up
     * when the evidence is written in the same script as the output, so a Hindi caption's names, which
     * have no capital letters and a different script, are not compared with their English spelling.
     */
    private fun isTranslation(
        translation: String,
        source: String,
        sourceWords: Set<String>,
    ): Boolean {
        val translated = numbers(translation)
        val preserved = numbers(source).all { it in translated }
        if (!preserved || !numbersPresent(translation, source, sourceWords)) return false
        return !mostlyLatin(source) || names(translation).all { it in sourceWords }
    }

    private fun entitiesPresent(
        output: String,
        evidence: String,
        evidenceWords: Set<String>,
    ): Boolean = numbersPresent(output, evidence, evidenceWords) && names(output).all { it in evidenceWords }

    /** Every number in [output] is in the evidence, as digits or as a small number written out. */
    private fun numbersPresent(
        output: String,
        evidence: String,
        evidenceWords: Set<String>,
    ): Boolean {
        val evidenceNumbers = numbers(evidence) + evidenceWords.mapNotNull { NUMBER_WORDS[it] }
        return numbers(output).all { it in evidenceNumbers }
    }

    /** The share of the output's content words that appear in the evidence. */
    private fun overlap(
        normalizedOutput: String,
        evidenceWords: Set<String>,
    ): Double {
        val content = normalizedOutput.split(' ').filter { it.isContentWord() }.toSet()
        if (content.isEmpty()) return 0.0
        return content.count { it in evidenceWords }.toDouble() / content.size
    }

    private fun String.isContentWord(): Boolean =
        length > MIN_TOKEN_LENGTH && this !in STOPWORDS && none { it.isDigit() }

    private fun numbers(text: String): Set<String> =
        NUMBER.findAll(asciiDigits(text)).map { canonicalNumber(it.value) }.toSet()

    /** `1,500` and `1,50,000` lose their grouping, a decimal comma becomes a point, trailing zeros go. */
    private fun canonicalNumber(number: String): String {
        val afterLastComma = number.substringAfterLast(',', missingDelimiterValue = "")
        val joined =
            when {
                ',' !in number -> number
                afterLastComma.length == THOUSANDS_GROUP -> number.replace(",", "")
                else -> number.replace(',', '.')
            }
        return if ('.' in joined) joined.trimEnd('0').trimEnd('.') else joined
    }

    /**
     * Capitalized words that name something. The first word of a sentence is capitalized anyway, so it
     * counts only when the next word is capitalized too, as in a full name.
     */
    private fun names(text: String): Set<String> {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC)
        val words = WORD.findAll(nfc).toList()
        return words
            .indices
            .filter { index ->
                val word = words[index].value
                word.length >= MIN_TOKEN_LENGTH &&
                    word.first().isUpperCase() &&
                    word.lowercase(Locale.ROOT) !in STOPWORDS &&
                    (!opensSentence(nfc, words, index) || continuesName(nfc, words, index))
            }.map { normalize(words[it].value) }
            .toSet()
    }

    private fun opensSentence(
        text: String,
        words: List<MatchResult>,
        index: Int,
    ): Boolean {
        if (index == 0) return true
        val gap = text.substring(words[index - 1].range.last + 1, words[index].range.first)
        return SENTENCE_END.containsMatchIn(gap)
    }

    private fun continuesName(
        text: String,
        words: List<MatchResult>,
        index: Int,
    ): Boolean {
        val next = words.getOrNull(index + 1) ?: return false
        return next.value.first().isUpperCase() && !opensSentence(text, words, index + 1)
    }

    private fun quotedStrings(text: String): List<String> =
        QUOTED.findAll(text).map { normalize(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()

    private fun mostlyLatin(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        return letters.count { it.code <= LATIN_EXTENDED_END }.toDouble() / letters.length >= HALF
    }

    private fun normalize(text: String): String =
        asciiDigits(Normalizer.normalize(text, Normalizer.Form.NFC))
            .lowercase(Locale.ROOT)
            .replace(NOT_A_WORD, " ")
            .trim()

    /** Digits of any script, such as Devanagari's, as ASCII, so `५` in a caption matches `5`. */
    private fun asciiDigits(text: String): String =
        buildString(text.length) {
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                if (Character.getType(codePoint) == Character.DECIMAL_DIGIT_NUMBER.toInt()) {
                    append(Character.digit(codePoint, DECIMAL))
                } else {
                    appendCodePoint(codePoint)
                }
                index += Character.charCount(codePoint)
            }
        }

    private const val DECIMAL = 10
    private const val LATIN_EXTENDED_END = 0x024F

    private val STOPWORDS =
        setOf(
            // English
            "the", "and", "for", "with", "from", "this", "that", "these", "those", "are", "was", "were", "you",
            "your", "they", "them", "their", "his", "her", "its", "our", "has", "have", "had", "but", "not", "all",
            "can", "will", "just", "how", "what", "when", "where", "why", "who", "into", "about", "out", "then",
            "than", "some", "very", "more", "most", "also", "here", "there", "video", "shows",
            // Spanish
            "los", "las", "del", "una", "uno", "con", "por", "para", "que", "como", "más", "mas", "pero", "este",
            "esta", "sus", "muy",
            // Romanized Hindi
            "hai", "hain", "aur", "bhi", "mein", "kya", "nahi", "yeh", "woh", "kar", "karo", "tha", "thi", "wala",
            "wali",
            // Hindi
            "है", "हैं", "और", "भी", "में", "का", "की", "के", "को", "से", "पर", "यह", "वह", "था", "थी", "कर", "नहीं",
        )

    /** Small numbers as captions write them, so `2 cups` from "दो कप" counts as preserved. */
    private val NUMBER_WORDS: Map<String, String> =
        mapOf(
            "0" to listOf("zero", "cero", "shunya", "शून्य"),
            "1" to listOf("one", "uno", "una", "ek", "एक"),
            "2" to listOf("two", "dos", "do", "दो"),
            "3" to listOf("three", "tres", "teen", "तीन"),
            "4" to listOf("four", "cuatro", "char", "chaar", "चार"),
            "5" to listOf("five", "cinco", "paanch", "panch", "पांच", "पाँच"),
            "6" to listOf("six", "seis", "chhe", "chhah", "छह", "छः"),
            "7" to listOf("seven", "siete", "saat", "सात"),
            "8" to listOf("eight", "ocho", "aath", "आठ"),
            "9" to listOf("nine", "nueve", "nau", "नौ"),
            "10" to listOf("ten", "diez", "das", "दस"),
            "11" to listOf("eleven", "once", "gyarah", "ग्यारह"),
            "12" to listOf("twelve", "doce", "barah", "बारह"),
        ).flatMap { (digit, words) -> words.map { it to digit } }.toMap()
}
