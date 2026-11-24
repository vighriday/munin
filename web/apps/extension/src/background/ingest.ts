// A watch report becomes a memory here, and the classifier runs here, before anything is written. A result the app must
// not process stores nothing at all, and takes back whatever an earlier, shorter reading of the same reel had stored.

import { SensitivityCategory, type SensitivityCategory as Category } from "@munin/ai/outputs";
import { SensitivityClassifier, sensitivityLevel } from "@munin/ai/sensitivity";
import { CAPTURE_SOURCE, type Reel } from "@munin/memory";
import { LanguageDetector, SensitivityLevel } from "@munin/router";
import { hashtagsIn, mergeHashtags } from "../capture/text.ts";
import type { WatchReport } from "../messages.ts";

const MAX_TOPICS = 8;

// Most protective first.
const SEVERITY: readonly Category[] = [
    SensitivityCategory.MINOR,
    SensitivityCategory.SEXUAL,
    SensitivityCategory.FINANCIAL,
    SensitivityCategory.HEALTH,
    SensitivityCategory.PERSONAL,
    SensitivityCategory.NONE,
];

function moreProtective(a: Category, b: Category): Category {
    return SEVERITY.indexOf(a) <= SEVERITY.indexOf(b) ? a : b;
}

function topicsFrom(hashtags: readonly string[], existing: readonly string[]): string[] {
    const topics = new Set(existing);
    for (const tag of hashtags) {
        if (topics.size >= MAX_TOPICS) break;
        topics.add(tag.replace(/^#/u, "").toLocaleLowerCase("en-US"));
    }
    return [...topics];
}

function oneDecimal(value: number): number {
    return Math.round(value * 10) / 10;
}

/**
 * The reel after this report, or `null` if nothing may be stored for it. `continuing` says the tab's last reel was this
 * one, so that coming back to it (or resuming after a pause in capture) isn't counted as watching it again.
 */
export function applyReport(latest: Reel | null, report: WatchReport, continuing: boolean): Reel | null {
    const { read } = report;
    const incoming = read.caption.trim();
    const existing = latest?.caption ?? "";
    const caption = incoming.length > existing.length ? incoming : existing;
    const creator = latest !== null && latest.creator !== "" ? latest.creator : read.creator.trim();
    if (caption === "" && creator === "") return latest;
    const hashtags = mergeHashtags(latest?.hashtags ?? [], read.hashtags, hashtagsIn(caption));
    const music = latest?.music ?? (read.music.trim() === "" ? undefined : read.music.trim());

    const found = SensitivityClassifier.classify([creator, caption, hashtags.join(" "), music ?? ""].join("\n"));
    const sensitivity = latest === null ? found : moreProtective(found, latest.sensitivity);
    if (sensitivityLevel(sensitivity) === SensitivityLevel.EXCLUDED) return null;

    const watchedAgain = latest !== null && report.newViewing && !continuing;
    return {
        id: report.reelId,
        source: CAPTURE_SOURCE[report.platform],
        creator,
        caption,
        hashtags,
        topics: topicsFrom(hashtags, latest?.topics ?? []),
        ...(music === undefined ? {} : { music }),
        language: LanguageDetector.detect(caption).code,
        watchedAt: report.at,
        dwellSeconds: oneDecimal((latest?.dwellSeconds ?? 0) + report.seconds),
        durationSeconds:
            report.durationSeconds > 0 ? Math.round(report.durationSeconds) : (latest?.durationSeconds ?? 0),
        rewatched: (latest?.rewatched ?? false) || report.replays > 0 || watchedAgain,
        saved: latest?.saved ?? false,
        sensitivity,
        ai: latest?.ai ?? {},
    };
}
