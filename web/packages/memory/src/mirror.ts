// The Mirror: what a person's viewing added up to. It works only on totals, so its narrative can run in Boost without
// any reel's text. Sensitive reels count toward the time but are never named.

import type { CardKind } from "@munin/ai/outputs";
import { cardFor } from "./cards.ts";
import { isSensitive } from "./sample.ts";
import type { Reel } from "./types.ts";

const DAY_MS = 86_400_000;
const WEEK_MS = 7 * DAY_MS;
const SAFE_LABEL = /^[\p{L}\p{N} _-]{1,40}$/u;

export interface Tally {
    readonly label: string;
    readonly count: number;
}

export interface WeekTotals {
    readonly reels: number;
    readonly minutes: number;
    readonly rewatched: number;
    readonly saved: number;
    /** Reels on sensitive topics: counted here, never named anywhere. */
    readonly sensitive: number;
    readonly topics: readonly Tally[];
    readonly kinds: readonly (Tally & { readonly kind: CardKind })[];
    readonly languages: readonly Tally[];
    readonly creators: readonly Tally[];
    /** Reels per day, oldest day first. */
    readonly byDay: readonly number[];
}

export interface Mirror {
    readonly thisWeek: WeekTotals;
    readonly lastWeek: WeekTotals;
}

function tally(values: readonly string[]): Tally[] {
    const counts = new Map<string, number>();
    for (const value of values) counts.set(value, (counts.get(value) ?? 0) + 1);
    return [...counts]
        .map(([label, count]) => ({ label, count }))
        .sort((a, b) => b.count - a.count || a.label.localeCompare(b.label));
}

function weekTotals(reels: readonly Reel[], start: number): WeekTotals {
    const open = reels.filter((reel) => !isSensitive(reel));
    const kindCounts = new Map<CardKind, number>();
    for (const reel of open) {
        const { kind } = cardFor(reel).content;
        kindCounts.set(kind, (kindCounts.get(kind) ?? 0) + 1);
    }
    const byDay = new Array<number>(7).fill(0);
    for (const reel of reels) {
        const day = Math.min(6, Math.max(0, Math.floor((reel.watchedAt - start) / DAY_MS)));
        byDay[day] = (byDay[day] ?? 0) + 1;
    }
    return {
        reels: reels.length,
        minutes: Math.round(reels.reduce((sum, reel) => sum + reel.dwellSeconds, 0) / 60),
        rewatched: reels.filter((reel) => reel.rewatched).length,
        saved: reels.filter((reel) => reel.saved).length,
        sensitive: reels.length - open.length,
        topics: tally(open.flatMap((reel) => reel.topics.slice(0, 1))),
        kinds: [...kindCounts]
            .map(([kind, count]) => ({ kind, label: kind.toLowerCase(), count }))
            .sort((a, b) => b.count - a.count),
        languages: tally(reels.map((reel) => reel.language)),
        creators: tally(open.map((reel) => reel.creator)),
        byDay,
    };
}

export function buildMirror(reels: readonly Reel[], now: number): Mirror {
    const thisWeekStart = now - WEEK_MS;
    const lastWeekStart = now - 2 * WEEK_MS;
    return {
        thisWeek: weekTotals(
            reels.filter((reel) => reel.watchedAt > thisWeekStart),
            thisWeekStart,
        ),
        lastWeek: weekTotals(
            reels.filter((reel) => reel.watchedAt > lastWeekStart && reel.watchedAt <= thisWeekStart),
            lastWeekStart,
        ),
    };
}

/** The totals as `label: number`, for the narrative prompts. Topic labels only; no reel's text. */
export function totalsRecord(week: WeekTotals): Record<string, number> {
    const record: Record<string, number> = {
        reels: week.reels,
        minutes: week.minutes,
        rewatched: week.rewatched,
        saved: week.saved,
    };
    for (const { label, count } of week.topics.slice(0, 5)) record[`topic ${label}`] = count;
    for (const { label, count } of week.kinds.slice(0, 5)) record[`kind ${label}`] = count;
    // Only a plain category label may travel with the totals.
    return Object.fromEntries(Object.entries(record).filter(([label]) => SAFE_LABEL.test(label)));
}

export function totalsText(week: WeekTotals): string {
    return Object.entries(totalsRecord(week))
        .map(([label, count]) => `${label}: ${String(count)}`)
        .join("\n");
}

function plural(count: number, one: string, many: string): string {
    return `${String(count)} ${count === 1 ? one : many}`;
}

/** The week in plain sentences when no model can write it. */
export function ruleMirrorNarrative(mirror: Mirror): string {
    const { thisWeek: week } = mirror;
    if (week.reels === 0) return "You haven't watched anything this week.";
    const parts = [
        `This week you watched ${plural(week.reels, "reel", "reels")} over ${plural(week.minutes, "minute", "minutes")}.`,
    ];
    const [top, next] = week.topics;
    if (top !== undefined) {
        parts.push(
            next === undefined
                ? `Most of it was ${top.label}.`
                : `${capitalize(top.label)} led with ${String(top.count)}, then ${next.label} with ${String(next.count)}.`,
        );
    }
    if (week.rewatched > 0) parts.push(`You went back to ${plural(week.rewatched, "reel", "reels")} a second time.`);
    return parts.join(" ");
}

function capitalize(text: string): string {
    return text.charAt(0).toUpperCase() + text.slice(1);
}

/** What changed between the two weeks, when no model can write it. */
export function ruleWeeklyNarrative(mirror: Mirror): string {
    const { thisWeek, lastWeek } = mirror;
    if (lastWeek.reels === 0) return "There's no earlier week to compare with yet.";
    const change = thisWeek.reels - lastWeek.reels;
    const lead =
        change === 0
            ? `You watched the same number of reels as last week, ${String(thisWeek.reels)}.`
            : `You watched ${plural(Math.abs(change), "reel", "reels")} ${change > 0 ? "more" : "fewer"} than last week.`;
    const before = new Map(lastWeek.topics.map(({ label, count }) => [label, count]));
    const shifts = thisWeek.topics
        .map(({ label, count }) => ({ label, delta: count - (before.get(label) ?? 0) }))
        .filter(({ delta }) => delta > 0)
        .sort((a, b) => b.delta - a.delta);
    const riser = shifts[0];
    return riser === undefined ? lead : `${lead} ${capitalize(riser.label)} grew the most, up ${String(riser.delta)}.`;
}
