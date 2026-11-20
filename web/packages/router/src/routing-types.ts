// The routing types, ported from core-routing's RoutingTypes.kt. Each Kotlin enum becomes a frozen object of string
// constants plus a union type of the same name: the strings are the Kotlin enum names, so a decision serializes the
// same way on both platforms, and freezing keeps them as immutable as Kotlin's enums.

import type { DetectedLanguage } from "./language-detector.ts";

/**
 * The gating level derived from what a piece of content is, mirroring `SensitivityLevel` in Android's `core-model`.
 * It gates frame retention, cloud opt-in and share guardrails.
 */
export const SensitivityLevel = Object.freeze({
    /** No restriction. */
    PUBLIC: "PUBLIC",

    /** On-device only (the default posture for everything). */
    PERSONAL: "PERSONAL",

    /** Extra guardrails: excluded from shares, never cloud-eligible. */
    SENSITIVE: "SENSITIVE",

    /** Must not be persisted at all (fail-closed; for example, detected minors). */
    EXCLUDED: "EXCLUDED",
} as const);
export type SensitivityLevel = (typeof SensitivityLevel)[keyof typeof SensitivityLevel];

/**
 * Whose data a piece of an AI request carries. Declared from least to most restrictive: a request is as restricted
 * as its most restrictive part.
 */
export const DataOrigin = Object.freeze({
    /** What a creator published: a caption, on-screen text, a transcript, a handle. */
    CREATOR_TEXT: "CREATOR_TEXT",

    /** Numbers and category labels about the user's own viewing, with no item text. */
    USER_AGGREGATE: "USER_AGGREGATE",

    /** The user's own words and history: searches, typed questions, which reels they watched. */
    USER_PRIVATE: "USER_PRIVATE",

    /** Image frames. They never leave the device. */
    PIXELS: "PIXELS",
} as const);
export type DataOrigin = (typeof DataOrigin)[keyof typeof DataOrigin];

// Least to most restrictive: the order DataOrigin declares them in, like the Kotlin enum's ordinals.
const DATA_ORIGIN_ORDER: readonly DataOrigin[] = Object.values(DataOrigin);

/** The most restrictive origin among `origins`; a request needs at least one part. */
export function mostRestrictive(origins: readonly DataOrigin[]): DataOrigin {
    if (origins.length === 0) throw new RangeError("a request carries at least one part");
    return origins.reduce((most, origin) =>
        DATA_ORIGIN_ORDER.indexOf(origin) > DATA_ORIGIN_ORDER.indexOf(most) ? origin : most,
    );
}

/** How far the user lets AI requests reach. */
export const PrivacyMode = Object.freeze({
    /** No network at all; every request runs on the device or uses the rules. */
    SEALED: "SEALED",

    /** The creator's words may use the cloud; the user's own data stays on the device. */
    BALANCED: "BALANCED",

    /** Balanced, plus minimized personal requests when the phone has no usable on-device model. */
    BOOST: "BOOST",
} as const);
export type PrivacyMode = (typeof PrivacyMode)[keyof typeof PrivacyMode];

/**
 * Every AI task Munin runs. Each task's {@link AI_TASK_TRAITS} give the origin of the data the task is built around;
 * the request's actual origin comes from its parts (a typed question makes a card chat user-private).
 */
export const AiTask = Object.freeze({
    CARD_EXTRACT: "CARD_EXTRACT",
    REEL_SUMMARY: "REEL_SUMMARY",
    TRANSLATE: "TRANSLATE",
    SENSITIVITY_SCREEN: "SENSITIVITY_SCREEN",
    CARD_CHAT: "CARD_CHAT",
    QUERY_PLAN: "QUERY_PLAN",
    ANSWER: "ANSWER",
    QUIZ: "QUIZ",
    TOPIC_DIGEST: "TOPIC_DIGEST",
    MIRROR_NARRATIVE: "MIRROR_NARRATIVE",
    WEEKLY_NARRATIVE: "WEEKLY_NARRATIVE",
    FRAME_DESCRIBE: "FRAME_DESCRIBE",
} as const);
export type AiTask = (typeof AiTask)[keyof typeof AiTask];

/** What a task is built around and how it may run: the properties of the Kotlin `AiTask` enum. */
export interface AiTaskTraits {
    /** The origin of the data the task is built around. */
    readonly origin: DataOrigin;

    /** A conversation: each turn goes where a chat goes. */
    readonly multiTurn: boolean;

    /** Has a minimized form that Boost may send to the cloud when no on-device model can serve it. */
    readonly minimizable: boolean;

    /** Exists to protect the cloud, so it never leaves the device. */
    readonly onDeviceOnly: boolean;
}

// The Kotlin enum's constructor: every flag defaults to false.
function traits(
    origin: DataOrigin,
    flags: Partial<Pick<AiTaskTraits, "multiTurn" | "minimizable" | "onDeviceOnly">> = {},
): AiTaskTraits {
    return Object.freeze({ origin, multiTurn: false, minimizable: false, onDeviceOnly: false, ...flags });
}

/** The traits of every {@link AiTask}. */
export const AI_TASK_TRAITS: Readonly<Record<AiTask, AiTaskTraits>> = Object.freeze({
    CARD_EXTRACT: traits(DataOrigin.CREATOR_TEXT),
    REEL_SUMMARY: traits(DataOrigin.CREATOR_TEXT),
    TRANSLATE: traits(DataOrigin.CREATOR_TEXT),
    SENSITIVITY_SCREEN: traits(DataOrigin.CREATOR_TEXT, { onDeviceOnly: true }),
    CARD_CHAT: traits(DataOrigin.CREATOR_TEXT, { multiTurn: true, minimizable: true }),
    QUERY_PLAN: traits(DataOrigin.USER_PRIVATE, { minimizable: true }),
    ANSWER: traits(DataOrigin.USER_PRIVATE),
    QUIZ: traits(DataOrigin.USER_PRIVATE),
    TOPIC_DIGEST: traits(DataOrigin.USER_PRIVATE),
    MIRROR_NARRATIVE: traits(DataOrigin.USER_AGGREGATE, { minimizable: true }),
    WEEKLY_NARRATIVE: traits(DataOrigin.USER_AGGREGATE, { minimizable: true }),
    FRAME_DESCRIBE: traits(DataOrigin.PIXELS),
});

/**
 * Where a request runs. The first four map one-to-one onto Firebase AI Logic's inference modes; the rest are Munin's
 * own outcomes.
 */
export const Route = Object.freeze({
    ON_DEVICE_ONLY: "ON_DEVICE_ONLY",
    PREFER_ON_DEVICE: "PREFER_ON_DEVICE",
    PREFER_IN_CLOUD: "PREFER_IN_CLOUD",
    ONLY_IN_CLOUD: "ONLY_IN_CLOUD",

    /** Run the on-device sensitivity screen first, then route again with its verdict. */
    SCREEN_FIRST: "SCREEN_FIRST",

    /** No model may or can serve it: the deterministic rules answer. */
    RULES: "RULES",

    /** Wait for the app to be in the foreground, where an on-device model can serve it. */
    DEFER: "DEFER",

    /** Excluded content: never processed. */
    REFUSE: "REFUSE",
} as const);
export type Route = (typeof Route)[keyof typeof Route];

/** True for every route that may send data to the cloud. */
export function mayUseCloud(route: Route): boolean {
    return route === Route.PREFER_ON_DEVICE || route === Route.PREFER_IN_CLOUD || route === Route.ONLY_IN_CLOUD;
}

/** What the request may carry to wherever it runs. */
export const PayloadForm = Object.freeze({
    FULL: "FULL",

    /** Only what the minimizers produce: totals, or the typed question with public context. */
    MINIMIZED: "MINIMIZED",

    /** Nothing is sent anywhere. */
    NONE: "NONE",
} as const);
export type PayloadForm = (typeof PayloadForm)[keyof typeof PayloadForm];

/** Why a request went where it did; each code has a user-facing sentence in the app and on the web. */
export const ReasonCode = Object.freeze({
    STAYED_PRIVATE_DATA: "STAYED_PRIVATE_DATA",
    STAYED_SENSITIVE: "STAYED_SENSITIVE",
    STAYED_PERSONAL: "STAYED_PERSONAL",
    STAYED_UNKNOWN_SENSITIVITY: "STAYED_UNKNOWN_SENSITIVITY",
    STAYED_PIXELS: "STAYED_PIXELS",
    STAYED_SEALED: "STAYED_SEALED",
    SCREENED_ON_DEVICE: "SCREENED_ON_DEVICE",
    REFUSED_EXCLUDED: "REFUSED_EXCLUDED",
    ON_DEVICE_PREFERRED: "ON_DEVICE_PREFERRED",
    CLOUD_TRANSLATION: "CLOUD_TRANSLATION",
    CLOUD_NANO_LANGUAGE: "CLOUD_NANO_LANGUAGE",
    CLOUD_TOO_LONG: "CLOUD_TOO_LONG",
    CLOUD_NO_ON_DEVICE_MODEL: "CLOUD_NO_ON_DEVICE_MODEL",
    CLOUD_CHAT: "CLOUD_CHAT",
    CLOUD_MINIMIZED_BOOST: "CLOUD_MINIMIZED_BOOST",
    CLOUD_ON_DEVICE_FAILED: "CLOUD_ON_DEVICE_FAILED",
    CLOUD_UNAVAILABLE: "CLOUD_UNAVAILABLE",
    SCREEN_BEFORE_CLOUD: "SCREEN_BEFORE_CLOUD",
    RULES_NO_MODEL: "RULES_NO_MODEL",
    DEFERRED_TO_FOREGROUND: "DEFERRED_TO_FOREGROUND",
} as const);
export type ReasonCode = (typeof ReasonCode)[keyof typeof ReasonCode];

/** True for the codes that explain a cloud route. */
export function explainsCloud(reason: ReasonCode): boolean {
    return reason.startsWith("CLOUD_") && reason !== ReasonCode.CLOUD_UNAVAILABLE;
}

/** The state of one on-device engine, as the router needs it. */
export const EngineAvailability = Object.freeze({
    READY: "READY",

    /** Ready but rate-limited right now; the engine retries with backoff, so it counts as usable. */
    BUSY: "BUSY",

    /** Out of its daily quota until local midnight. */
    EXHAUSTED: "EXHAUSTED",
    DOWNLOADING: "DOWNLOADING",
    ABSENT: "ABSENT",
} as const);
export type EngineAvailability = (typeof EngineAvailability)[keyof typeof EngineAvailability];

/** True for an engine that can serve a request now: ready, or busy and retrying. */
export function usable(engine: EngineAvailability): boolean {
    return engine === EngineAvailability.READY || engine === EngineAvailability.BUSY;
}

/** What the device can do for this request right now. */
export interface DeviceState {
    readonly nano: EngineAvailability;
    readonly gemma: EngineAvailability;
    readonly foreground: boolean;
    readonly online: boolean;
    readonly metered: boolean;
}

/** Whether the cloud can be used at all right now. */
export interface CloudState {
    readonly configured: boolean;
    readonly enabled: boolean;
    readonly budgetLeft: number;
}

/**
 * One AI request, described by everything the policy looks at. The counts are whole numbers, like the Kotlin `Int`s
 * they mirror.
 */
export interface RouteRequest {
    readonly task: AiTask;
    readonly origin: DataOrigin;
    readonly sensitivity: SensitivityLevel;
    readonly sensitivityKnown: boolean;
    readonly language: DetectedLanguage;
    readonly estimatedTokens: number;
    readonly device: DeviceState;
    readonly mode: PrivacyMode;
    readonly cloud: CloudState;
    readonly nanoTokenBudget: number;
    readonly gemmaTokenBudget: number;
}

/** Where a request runs, what it may carry, and why. */
export interface RouteDecision {
    readonly route: Route;
    readonly payload: PayloadForm;
    readonly reasons: readonly ReasonCode[];
}
