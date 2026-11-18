package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory

/**
 * On-device sensitivity classification. Assigns a [SensitivityCategory] to a
 * memory's text so the sensitivity gates — already present in every aggregate/export query — finally
 * protect real data (before this, every memory was NONE and the gates excluded nothing). Runs entirely
 * on-device; text never leaves the phone. This deterministic keyword/pattern pass is the honest first
 * implementation; a model-based classifier can replace it behind this same interface later.
 */
fun interface SensitivityClassifier {
    fun classify(text: String): SensitivityCategory
}
