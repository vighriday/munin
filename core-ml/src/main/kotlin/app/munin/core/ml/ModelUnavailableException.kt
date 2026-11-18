package app.munin.core.ml

/**
 * Signals that an on-device model could not be used — not present (not yet downloaded), failed to
 * load, or produced no output. It is a NORMAL, expected condition (the fallback
 * ladder), not a crash: callers catch it and walk down to the next rung (e.g. EmbeddingGemma →
 * deterministic bag-of-words), so the pipeline degrades honestly instead of failing.
 */
class ModelUnavailableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
