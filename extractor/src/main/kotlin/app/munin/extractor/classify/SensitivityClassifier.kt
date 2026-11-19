package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory

/**
 * On-device sensitivity classification. Assigns a [SensitivityCategory] to a
 * memory's text so the sensitivity gates — already present in every aggregate/export query — finally
 * protect real data (before this, every memory was NONE and the gates excluded nothing). Runs entirely
 * on-device; text never leaves the phone.
 */
fun interface SensitivityClassifier {
    fun classify(text: String): SensitivityCategory

    /**
     * Whether [classify] reads text in [languageCode], a code from the routing language detector (`en`,
     * `hi`, `hi-Latn`, `es`, `ko`, `und`). For a language a classifier doesn't cover, a NONE result means
     * "not checked", not "safe", so callers must treat the text's sensitivity as unknown. A classifier
     * covers no language unless it says so.
     */
    fun covers(languageCode: String): Boolean = false
}
