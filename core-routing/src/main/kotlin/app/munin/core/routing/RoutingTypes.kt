package app.munin.core.routing

import app.munin.core.model.SensitivityLevel

/**
 * Whose data a piece of an AI request carries. Declared from least to most restrictive: a request is
 * as restricted as its most restrictive part.
 */
enum class DataOrigin {
    /** What a creator published: a caption, on-screen text, a transcript, a handle. */
    CREATOR_TEXT,

    /** Numbers and category labels about the user's own viewing, with no item text. */
    USER_AGGREGATE,

    /** The user's own words and history: searches, typed questions, which reels they watched. */
    USER_PRIVATE,

    /** Image frames. They never leave the device. */
    PIXELS,
    ;

    companion object {
        /** The most restrictive origin among [origins]; a request needs at least one part. */
        fun mostRestrictive(origins: Collection<DataOrigin>): DataOrigin {
            require(origins.isNotEmpty()) { "a request carries at least one part" }
            return origins.max()
        }
    }
}

/** How far the user lets AI requests reach. */
enum class PrivacyMode {
    /** No network at all; every request runs on the device or uses the rules. */
    SEALED,

    /** The creator's words may use the cloud; the user's own data stays on the device. */
    BALANCED,

    /** Balanced, plus minimized personal requests when the phone has no usable on-device model. */
    BOOST,
}

/**
 * Every AI task Munin runs. [origin] is the origin of the data the task is built around; the request's
 * actual origin comes from its parts (a typed question makes a card chat user-private).
 */
enum class AiTask(
    val origin: DataOrigin,
    val multiTurn: Boolean = false,
    val minimizable: Boolean = false,
    val onDeviceOnly: Boolean = false,
) {
    CARD_EXTRACT(DataOrigin.CREATOR_TEXT),
    REEL_SUMMARY(DataOrigin.CREATOR_TEXT),
    TRANSLATE(DataOrigin.CREATOR_TEXT),
    SENSITIVITY_SCREEN(DataOrigin.CREATOR_TEXT, onDeviceOnly = true),
    CARD_CHAT(DataOrigin.CREATOR_TEXT, multiTurn = true, minimizable = true),
    QUERY_PLAN(DataOrigin.USER_PRIVATE, minimizable = true),
    ANSWER(DataOrigin.USER_PRIVATE),
    QUIZ(DataOrigin.USER_PRIVATE),
    TOPIC_DIGEST(DataOrigin.USER_PRIVATE),
    MIRROR_NARRATIVE(DataOrigin.USER_AGGREGATE, minimizable = true),
    WEEKLY_NARRATIVE(DataOrigin.USER_AGGREGATE, minimizable = true),
    FRAME_DESCRIBE(DataOrigin.PIXELS),
}

/**
 * Where a request runs. The first four map one-to-one onto Firebase AI Logic's inference modes; the
 * rest are Munin's own outcomes.
 */
enum class Route {
    ON_DEVICE_ONLY,
    PREFER_ON_DEVICE,
    PREFER_IN_CLOUD,
    ONLY_IN_CLOUD,

    /** Run the on-device sensitivity screen first, then route again with its verdict. */
    SCREEN_FIRST,

    /** No model may or can serve it: the deterministic rules answer. */
    RULES,

    /** Wait for the app to be in the foreground, where an on-device model can serve it. */
    DEFER,

    /** Excluded content: never processed. */
    REFUSE,
    ;

    /** True for every route that may send data to the cloud. */
    val mayUseCloud: Boolean get() = this == PREFER_ON_DEVICE || this == PREFER_IN_CLOUD || this == ONLY_IN_CLOUD
}

/** What the request may carry to wherever it runs. */
enum class PayloadForm {
    FULL,

    /** Only what the minimizers produce: totals, or the typed question with public context. */
    MINIMIZED,

    /** Nothing is sent anywhere. */
    NONE,
}

/** Why a request went where it did; each code has a user-facing sentence in the app and on the web. */
enum class ReasonCode {
    STAYED_PRIVATE_DATA,
    STAYED_SENSITIVE,
    STAYED_PERSONAL,
    STAYED_UNKNOWN_SENSITIVITY,
    STAYED_PIXELS,
    STAYED_SEALED,
    SCREENED_ON_DEVICE,
    REFUSED_EXCLUDED,
    ON_DEVICE_PREFERRED,
    CLOUD_TRANSLATION,
    CLOUD_NANO_LANGUAGE,
    CLOUD_TOO_LONG,
    CLOUD_NO_ON_DEVICE_MODEL,
    CLOUD_CHAT,
    CLOUD_MINIMIZED_BOOST,
    CLOUD_ON_DEVICE_FAILED,
    CLOUD_UNAVAILABLE,
    SCREEN_BEFORE_CLOUD,
    RULES_NO_MODEL,
    DEFERRED_TO_FOREGROUND,
    ;

    /** True for the codes that explain a cloud route. */
    val explainsCloud: Boolean get() = name.startsWith("CLOUD_") && this != CLOUD_UNAVAILABLE
}

/** The state of one on-device engine, as the router needs it. */
enum class EngineAvailability {
    READY,

    /** Ready but rate-limited right now; the engine retries with backoff, so it counts as usable. */
    BUSY,

    /** Out of its daily quota until local midnight. */
    EXHAUSTED,
    DOWNLOADING,
    ABSENT,
    ;

    val usable: Boolean get() = this == READY || this == BUSY
}

/** What the device can do for this request right now. */
data class DeviceState(
    val nano: EngineAvailability,
    val gemma: EngineAvailability,
    val foreground: Boolean,
    val online: Boolean,
    val metered: Boolean,
)

/** Whether the cloud can be used at all right now. */
data class CloudState(
    val configured: Boolean,
    val enabled: Boolean,
    val budgetLeft: Int,
)

/** One AI request, described by everything the policy looks at. */
data class RouteRequest(
    val task: AiTask,
    val origin: DataOrigin,
    val sensitivity: SensitivityLevel,
    val sensitivityKnown: Boolean,
    val language: DetectedLanguage,
    val estimatedTokens: Int,
    val device: DeviceState,
    val mode: PrivacyMode,
    val cloud: CloudState,
    val nanoTokenBudget: Int,
    val gemmaTokenBudget: Int,
)

/** Where a request runs, what it may carry, and why. */
data class RouteDecision(
    val route: Route,
    val payload: PayloadForm,
    val reasons: List<ReasonCode>,
)
