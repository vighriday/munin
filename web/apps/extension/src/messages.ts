// What the capture script tells the service worker. A page can't be trusted to shape these, so each one is validated
// before anything acts on it.

import { PLATFORMS, type Platform } from "./capture/address.ts";

/** What was read from a reel: the visible words only, never comments. */
export interface ReelRead {
    readonly creator: string;
    readonly caption: string;
    readonly hashtags: readonly string[];
    readonly music: string;
}

/** Watch time since the last report for one viewing of one reel. */
export interface WatchReport {
    readonly reelId: string;
    readonly platform: Platform;
    readonly seconds: number;
    readonly replays: number;
    readonly durationSeconds: number;
    /** True on a viewing's first report. A pause doesn't start a new viewing. */
    readonly newViewing: boolean;
    readonly read: ReelRead;
    readonly at: number;
}

export type CaptureState = "idle" | "watching" | "waiting" | "held" | "ad" | "changed";

/** Why capture is holding off on a reel page. */
export type Refusal = "comments" | "messages" | "text-entry" | "dialog" | "item-changed";

export interface TabStatus {
    readonly state: CaptureState;
    readonly platform: Platform | null;
    readonly refusal: Refusal | null;
    readonly reelId: string | null;
}

export type ContentMessage =
    | { readonly type: "munin/report"; readonly report: WatchReport }
    | { readonly type: "munin/withdraw"; readonly reelId: string }
    | { readonly type: "munin/status"; readonly status: TabStatus };

export const MAX_CREATOR = 200;
export const MAX_CAPTION = 10_000;
export const MAX_MUSIC = 300;
export const MAX_HASHTAGS = 60;
const MAX_HASHTAG = 120;
const MAX_REPORT_SECONDS = 3600;
const MAX_REPLAYS = 1000;
const MAX_DURATION_SECONDS = 86_400;

const REEL_ID = /^(?:yt|ig):[A-Za-z0-9_-]{6,64}$/u;
const STATES: readonly string[] = ["idle", "watching", "waiting", "held", "ad", "changed"];
const REFUSALS: readonly string[] = ["comments", "messages", "text-entry", "dialog", "item-changed"];

function inRange(value: unknown, max: number): value is number {
    return typeof value === "number" && Number.isFinite(value) && value >= 0 && value <= max;
}

function text(value: unknown, max: number): value is string {
    return typeof value === "string" && value.length <= max;
}

function isPlatform(value: unknown): value is Platform {
    return (PLATFORMS as readonly unknown[]).includes(value);
}

function parseRead(value: unknown): ReelRead | null {
    if (typeof value !== "object" || value === null) return null;
    const { creator, caption, hashtags, music } = value as Record<string, unknown>;
    if (!text(creator, MAX_CREATOR) || !text(caption, MAX_CAPTION) || !text(music, MAX_MUSIC)) return null;
    if (!Array.isArray(hashtags) || hashtags.length > MAX_HASHTAGS) return null;
    const tags: string[] = [];
    for (const tag of hashtags as unknown[]) {
        if (!text(tag, MAX_HASHTAG)) return null;
        tags.push(tag);
    }
    return { creator, caption, hashtags: tags, music };
}

function parseReport(value: unknown): WatchReport | null {
    if (typeof value !== "object" || value === null) return null;
    const { reelId, platform, seconds, replays, durationSeconds, newViewing, read, at } = value as Record<
        string,
        unknown
    >;
    if (typeof reelId !== "string" || !REEL_ID.test(reelId) || !isPlatform(platform)) return null;
    if (!reelId.startsWith(platform === "youtube" ? "yt:" : "ig:")) return null;
    if (!inRange(seconds, MAX_REPORT_SECONDS) || !inRange(replays, MAX_REPLAYS)) return null;
    if (!inRange(durationSeconds, MAX_DURATION_SECONDS) || typeof newViewing !== "boolean") return null;
    if (typeof at !== "number" || !Number.isFinite(at) || at <= 0) return null;
    const parsed = parseRead(read);
    if (parsed === null) return null;
    return { reelId, platform, seconds, replays, durationSeconds, newViewing, read: parsed, at };
}

function parseStatus(value: unknown): TabStatus | null {
    if (typeof value !== "object" || value === null) return null;
    const { state, platform, refusal, reelId } = value as Record<string, unknown>;
    if (typeof state !== "string" || !STATES.includes(state)) return null;
    if (platform !== null && !isPlatform(platform)) return null;
    if (refusal !== null && (typeof refusal !== "string" || !REFUSALS.includes(refusal))) return null;
    if (reelId !== null && (typeof reelId !== "string" || !REEL_ID.test(reelId))) return null;
    return {
        state: state as CaptureState,
        platform,
        refusal: refusal as Refusal | null,
        reelId,
    };
}

/** Checks a message from a content script. Anything that isn't exactly right is `null`. */
export function parseContentMessage(value: unknown): ContentMessage | null {
    if (typeof value !== "object" || value === null) return null;
    const message = value as { type?: unknown; report?: unknown; reelId?: unknown; status?: unknown };
    switch (message.type) {
        case "munin/report": {
            const report = parseReport(message.report);
            return report === null ? null : { type: "munin/report", report };
        }
        case "munin/withdraw": {
            const { reelId } = message;
            return typeof reelId === "string" && REEL_ID.test(reelId) ? { type: "munin/withdraw", reelId } : null;
        }
        case "munin/status": {
            const status = parseStatus(message.status);
            return status === null ? null : { type: "munin/status", status };
        }
        default:
            return null;
    }
}
