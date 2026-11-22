// The typed output of each AI task, matching the schemas in shared/prompts/tasks.json.

import type { AiTask } from "@munin/router";

/** The kind of a knowledge card. The names match the Android app's `CardKind`. */
export const CardKind = Object.freeze({
    RECIPE: "RECIPE",
    WORKOUT: "WORKOUT",
    PRODUCT: "PRODUCT",
    PLACE: "PLACE",
    TUTORIAL: "TUTORIAL",
    OPINION: "OPINION",
    GENERIC: "GENERIC",
} as const);
export type CardKind = (typeof CardKind)[keyof typeof CardKind];

/** What a piece of content is. The names and the level mapping match the Android app's `SensitivityCategory`. */
export const SensitivityCategory = Object.freeze({
    NONE: "NONE",
    PERSONAL: "PERSONAL",
    HEALTH: "HEALTH",
    FINANCIAL: "FINANCIAL",
    SEXUAL: "SEXUAL",
    MINOR: "MINOR",
} as const);
export type SensitivityCategory = (typeof SensitivityCategory)[keyof typeof SensitivityCategory];

/** When a question says the video was watched. */
export const TimeWindow = Object.freeze({
    ANY: "ANY",
    TODAY: "TODAY",
    THIS_WEEK: "THIS_WEEK",
    LAST_WEEK: "LAST_WEEK",
    THIS_MONTH: "THIS_MONTH",
} as const);
export type TimeWindow = (typeof TimeWindow)[keyof typeof TimeWindow];

export interface CardDraft {
    readonly kind: CardKind;
    readonly title: string;
    readonly ingredients: readonly string[];
    readonly steps: readonly string[];
    readonly items: readonly string[];
    readonly places: readonly string[];
    readonly confidence: number;
}

export interface ReelSummary {
    readonly summary: string;
    readonly topics: readonly string[];
}

export interface Translation {
    readonly sourceLanguage: string;
    readonly englishText: string;
    readonly notes: string | null;
}

export interface SensitivityVerdict {
    readonly category: SensitivityCategory;
    readonly confidence: number;
}

export interface QueryPlan {
    readonly keywords: readonly string[];
    readonly expansions: readonly string[];
    readonly creators: readonly string[];
    readonly topics: readonly string[];
    readonly kinds: readonly CardKind[];
    readonly timeWindow: TimeWindow;
    readonly language: string;
}

export interface QuizItem {
    readonly question: string;
    readonly options: readonly string[];
    readonly answerIndex: number;
}

export interface TopicPoint {
    readonly text: string;
    readonly sourceIds: readonly string[];
}

export interface TopicDigest {
    readonly points: readonly TopicPoint[];
}

export interface FrameNote {
    readonly objects: readonly string[];
    readonly visibleText: readonly string[];
}

/** The output type of each task. Free-text tasks produce a string. */
export interface TaskOutputs extends Record<AiTask, unknown> {
    CARD_EXTRACT: CardDraft;
    REEL_SUMMARY: ReelSummary;
    TRANSLATE: Translation;
    SENSITIVITY_SCREEN: SensitivityVerdict;
    CARD_CHAT: string;
    QUERY_PLAN: QueryPlan;
    ANSWER: string;
    QUIZ: QuizItem;
    TOPIC_DIGEST: TopicDigest;
    MIRROR_NARRATIVE: string;
    WEEKLY_NARRATIVE: string;
    FRAME_DESCRIBE: FrameNote;
}
