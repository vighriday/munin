package app.munin.extractor

/**
 * Stamped into every field's provenance and used as an idempotency key. Bump when
 * extraction logic changes so reprocessing knows a re-run may improve fields.
 */
const val EXTRACTOR_VERSION: String = "munin-extractor@0.1.0"
