package app.munin.core.model

/** The signal class a value was derived from. */
enum class Modality { OCR, ASR, CAPTION, VISION, BEHAVIORAL, FUSED }

/**
 * Where the inference runner executed. `CLOUD_OPTIN` is per-item, consent-gated,
 * and client-side-encrypted — raw media never egresses.
 */
enum class RunnerTier { ON_DEVICE_HIGH, ON_DEVICE_LOW, CLOUD_OPTIN }

/** Short-form source app; drives capture-adapter selection and provenance. */
enum class SourceApp {
    INSTAGRAM_REELS,
    TIKTOK,
    YOUTUBE_SHORTS,
    SNAPCHAT_SPOTLIGHT,
    FACEBOOK_REELS,
    GENERIC,
    UNKNOWN,

    /**
     * One of the original, synthetic sample reels bundled with Munin (`shared/sample-memory.json`),
     * loaded on request so every feature can be tried without capturing anything. Stored like any
     * memory; capture never produces it.
     */
    SAMPLE,
}

/** How the user was watching — inferred from sensors + attention. */
enum class ObservationMode { ACTIVE, PASSIVE, BACKGROUND, UNKNOWN }

/** Per-field honesty state — a field is degraded/failed, never fabricated. */
enum class SignalState { OK, DEGRADED, FAILED }

/**
 * Typed-extraction content kind — routes a Memory Object to the correct extraction
 * schema (topic routing). Includes `OPINION` and `PLACE`
 * (cross-document reconciliation).
 */
enum class ExtractionKind { RECIPE, WORKOUT, PRODUCT, PLACE, TUTORIAL, OPINION, OTHER }
