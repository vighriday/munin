package app.munin.core.routing

import app.munin.core.model.SensitivityCategory

/**
 * Reads how sensitive a piece of text is, on the device and with no model. The AI service depends on this
 * interface and the extractor's classifier implements it, so neither module depends on the other.
 */
interface TextSensitivity {
    /** The highest-severity category the text matches. */
    fun classify(text: String): SensitivityCategory

    /**
     * Whether a [SensitivityCategory.NONE] result for [text] can be trusted, given its [languageCode]
     * from [LanguageDetector]. When false, a clean result means "not checked" rather than "safe".
     */
    fun reads(
        text: String,
        languageCode: String,
    ): Boolean
}
