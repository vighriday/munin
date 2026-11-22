// Turning the shared sample reels into memories, through the same gates a captured reel goes through.

import { SensitivityCategory } from "@munin/ai/outputs";
import { SensitivityClassifier } from "@munin/ai/sensitivity";
import type { Reel, SampleFile } from "./types.ts";

const HOUR_MS = 3_600_000;

/** The `source` of a reel from the sample memory. */
export const SAMPLE_SOURCE = "SAMPLE";

/** Builds memories from a sample file. Anything classified as about a minor is never stored. */
export function reelsFromSample(file: SampleFile, now: number): Reel[] {
    return file.reels.flatMap((sample) => {
        const sensitivity = SensitivityClassifier.classify(sample.caption);
        if (sensitivity === SensitivityCategory.MINOR) return [];
        return [
            {
                id: sample.id,
                source: SAMPLE_SOURCE,
                creator: sample.creator,
                caption: sample.caption,
                hashtags: sample.hashtags,
                topics: sample.topics,
                language: sample.language,
                watchedAt: now - sample.hoursAgo * HOUR_MS,
                dwellSeconds: sample.dwellSeconds,
                durationSeconds: sample.durationSeconds,
                rewatched: sample.rewatched,
                saved: sample.saved,
                sensitivity,
                ai: {},
            },
        ];
    });
}

/** True for a reel that general surfaces must not show: health, money, sexual or personal content. */
export function isSensitive(reel: Pick<Reel, "sensitivity">): boolean {
    return reel.sensitivity !== SensitivityCategory.NONE;
}
