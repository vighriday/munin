import { SensitivityCategory } from "@munin/ai/outputs";
import type { Reel } from "@munin/memory";
import { describe, expect, test } from "vitest";
import { applyReport } from "../src/background/ingest.ts";
import type { WatchReport } from "../src/messages.ts";

function report(overrides: Partial<WatchReport> = {}): WatchReport {
    return {
        reelId: "yt:abcDEF12345",
        platform: "youtube",
        seconds: 12.34,
        replays: 0,
        durationSeconds: 29.7,
        newViewing: true,
        read: {
            creator: "@homecook",
            caption: "Best dal in ten minutes #dal",
            hashtags: ["#dal"],
            music: "Original sound",
        },
        at: 5000,
        ...overrides,
    };
}

function stored(overrides: Partial<Reel> = {}): Reel {
    const reel = applyReport(null, report(), false);
    if (reel === null) throw new Error("the base report should store");
    return { ...reel, ...overrides };
}

describe("a first report", () => {
    test("becomes a memory", () => {
        expect(applyReport(null, report(), false)).toEqual({
            id: "yt:abcDEF12345",
            source: "YOUTUBE_SHORTS",
            creator: "@homecook",
            caption: "Best dal in ten minutes #dal",
            hashtags: ["#dal"],
            topics: ["dal"],
            music: "Original sound",
            language: "en",
            watchedAt: 5000,
            dwellSeconds: 12.3,
            durationSeconds: 30,
            rewatched: false,
            saved: false,
            sensitivity: SensitivityCategory.NONE,
            ai: {},
        });
    });

    test("names Instagram as its source", () => {
        const reel = applyReport(null, report({ reelId: "ig:CxYzAbC12_d", platform: "instagram" }), false);
        expect(reel?.source).toBe("INSTAGRAM_REELS");
    });

    test("with no music line stores none", () => {
        const reel = applyReport(null, report({ read: { ...report().read, music: "" } }), false);
        expect(reel).not.toHaveProperty("music");
    });

    test("keeps Hindi intact and detects it", () => {
        const caption = "दाल तड़का घर पर बनाने का आसान तरीका #घरकाखाना";
        const reel = applyReport(null, report({ read: { ...report().read, caption, hashtags: [] } }), false);
        expect(reel?.caption).toBe(caption);
        expect(reel?.hashtags).toEqual(["#घरकाखाना"]);
        expect(reel?.language).toBe("hi");
    });

    test("with nothing readable stores nothing", () => {
        const empty = report({ read: { creator: "  ", caption: " ", hashtags: [], music: "" } });
        expect(applyReport(null, empty, false)).toBeNull();
    });
});

describe("the sensitivity gate", () => {
    const MINOR_TEXT = "my 8 year old daughter's first day at school";

    test("an excluded caption stores nothing at all", () => {
        expect(applyReport(null, report({ read: { ...report().read, caption: MINOR_TEXT } }), false)).toBeNull();
    });

    test("an excluded creator name stores nothing at all", () => {
        expect(applyReport(null, report({ read: { ...report().read, creator: MINOR_TEXT } }), false)).toBeNull();
    });

    test("a caption that becomes excluded when expanded takes back the memory", () => {
        const expanded = { ...report().read, caption: `Best dal in ten minutes #dal, ${MINOR_TEXT}` };
        expect(applyReport(stored(), report({ read: expanded }), false)).toBeNull();
    });

    test("a sensitive reel is kept with its category", () => {
        const caption = "how I manage my diabetes with this one change";
        const reel = applyReport(null, report({ read: { ...report().read, caption } }), false);
        expect(reel?.sensitivity).toBe(SensitivityCategory.HEALTH);
    });

    test("a reel doesn't become less protected", () => {
        const earlier = stored({ sensitivity: SensitivityCategory.HEALTH });
        expect(applyReport(earlier, report(), false)?.sensitivity).toBe(SensitivityCategory.HEALTH);
    });
});

describe("watching again", () => {
    test("adds to the one memory", () => {
        const reel = applyReport(stored(), report({ seconds: 5, at: 9000, newViewing: false }), true);
        expect(reel?.id).toBe("yt:abcDEF12345");
        expect(reel?.dwellSeconds).toBe(17.3);
        expect(reel?.watchedAt).toBe(9000);
        expect(reel?.rewatched).toBe(false);
    });

    test("a new viewing later on marks it rewatched", () => {
        expect(applyReport(stored(), report({ seconds: 5 }), false)?.rewatched).toBe(true);
    });

    test("a loop marks it rewatched", () => {
        expect(applyReport(stored(), report({ replays: 1, newViewing: false }), true)?.rewatched).toBe(true);
    });

    test("carrying on in the same tab isn't a rewatch", () => {
        expect(applyReport(stored(), report({ seconds: 5, newViewing: true }), true)?.rewatched).toBe(false);
    });

    test("once rewatched, stays rewatched", () => {
        const earlier = stored({ rewatched: true });
        expect(applyReport(earlier, report({ newViewing: false }), true)?.rewatched).toBe(true);
    });

    test("keeps the longest caption", () => {
        const longer = { ...report().read, caption: "Best dal in ten minutes #dal: soak, boil, temper with cumin" };
        expect(applyReport(stored(), report({ read: longer }), true)?.caption).toBe(longer.caption);
        const shorter = { ...report().read, caption: "Best dal" };
        expect(applyReport(stored(), report({ read: shorter }), true)?.caption).toBe("Best dal in ten minutes #dal");
    });

    test("gathers hashtags without repeating them", () => {
        const read = { ...report().read, hashtags: ["#DAL", "#dinner"] };
        expect(applyReport(stored(), report({ read }), true)?.hashtags).toEqual(["#dal", "#dinner"]);
    });

    test("keeps the person's save and what AI added", () => {
        const earlier = stored({ saved: true, ai: { readAt: 42 } });
        const reel = applyReport(earlier, report({ newViewing: false }), true);
        expect(reel?.saved).toBe(true);
        expect(reel?.ai).toEqual({ readAt: 42 });
    });

    test("a report without a duration keeps the one it had", () => {
        expect(applyReport(stored(), report({ durationSeconds: 0 }), true)?.durationSeconds).toBe(30);
    });
});
