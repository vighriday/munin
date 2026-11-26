// The records Munin keeps. Every AI output is stored with the provenance that says where it was computed.

import type { CardKind, Engine, ReelSummary, SensitivityCategory, Translation } from "@munin/ai";
import type { ReasonCode, Route } from "@munin/router";

/** Where a piece of AI output came from: what the engine chip shows. */
export interface Provenance {
    readonly engine: Engine;
    readonly modelId: string;
    readonly route: Route;
    readonly reasons: readonly ReasonCode[];
    readonly at: number;
}

/** One field value and how sure Munin is of it, on the Android app's confidence ladder. */
export interface CardValue {
    readonly text: string;
    readonly confidence: number;
}

export type CardFieldKey = "ingredients" | "steps" | "items" | "places";

export interface CardContent {
    readonly kind: CardKind;
    readonly title: string;
    readonly fields: Readonly<Record<CardFieldKey, readonly CardValue[]>>;
}

/** What an AI engine has added to a reel. */
export interface ReelAi {
    /** When an engine last read this reel, whether or not its output survived grounding. */
    readonly readAt?: number;
    readonly summary?: { readonly value: ReelSummary; readonly provenance: Provenance };
    readonly card?: { readonly value: CardContent; readonly provenance: Provenance };
    readonly translation?: { readonly value: Translation; readonly provenance: Provenance };
}

/** One short video the person watched. */
export interface Reel {
    readonly id: string;
    /** Where the reel came from; `SAMPLE` for the sample memory. */
    readonly source: string;
    readonly creator: string;
    readonly caption: string;
    readonly hashtags: readonly string[];
    readonly topics: readonly string[];
    /** The track or sound line, when the site shows one. */
    readonly music?: string;
    readonly language: string;
    readonly watchedAt: number;
    readonly dwellSeconds: number;
    readonly durationSeconds: number;
    readonly rewatched: boolean;
    readonly saved: boolean;
    readonly sensitivity: SensitivityCategory;
    readonly ai: ReelAi;
}

/** A reel in `shared/sample-memory.json`. */
export interface SampleReel {
    readonly id: string;
    readonly creator: string;
    readonly language: string;
    readonly kind: CardKind;
    readonly topics: readonly string[];
    readonly hashtags: readonly string[];
    readonly caption: string;
    readonly hoursAgo: number;
    readonly dwellSeconds: number;
    readonly durationSeconds: number;
    readonly rewatched: boolean;
    readonly saved: boolean;
}

export interface SampleFile {
    readonly version: number;
    readonly reels: readonly SampleReel[];
}
