import { describe, expect, test } from "vitest";
import { parseReelUrl, type ReelAddress } from "../src/capture/address.ts";
import type { PlayerSample } from "../src/capture/clock.ts";
import type { LocatedReel, Verdict } from "../src/capture/gate.ts";
import {
    CaptureTracker,
    MIN_WATCH_SECONDS,
    REPORT_EVERY_SECONDS,
    UNKNOWN_GRACE_MS,
    type TrackerStep,
} from "../src/capture/tracker.ts";
import type { ReelRead, WatchReport } from "../src/messages.ts";

const A = parseReelUrl("https://www.youtube.com/shorts/aaaaaaaaaaa")!;
const B = parseReelUrl("https://www.youtube.com/shorts/bbbbbbbbbbb")!;
const PLAYER: Verdict = { kind: "player", reel: {} as LocatedReel };

const READ_A: ReelRead = { creator: "@a", caption: "first caption", hashtags: ["#one"], music: "" };
const READ_B: ReelRead = { creator: "@b", caption: "second caption", hashtags: [], music: "" };

function playing(at: number, position: number, source = "blob:a", extra: Partial<PlayerSample> = {}): PlayerSample {
    return {
        at,
        tabVisible: true,
        paused: false,
        ended: false,
        readyState: 4,
        position,
        duration: 60,
        source,
        ...extra,
    };
}

/** Drives a tracker one second at a time. */
class Drive {
    readonly tracker = new CaptureTracker();
    readonly reports: WatchReport[] = [];
    readonly withdrawn: string[] = [];
    at = 1_000_000;
    position = 0;
    last: TrackerStep | null = null;

    step(
        address: ReelAddress | null,
        verdict: Verdict | null,
        options: { read?: ReelRead | null; source?: string; sample?: Partial<PlayerSample>; noSample?: boolean } = {},
    ): TrackerStep {
        this.at += 1000;
        this.position += 1;
        const sample = options.noSample
            ? null
            : playing(this.at, this.position, options.source ?? "blob:a", options.sample);
        const step = this.tracker.observe({
            at: this.at,
            address,
            verdict,
            sample: verdict?.kind === "player" ? sample : null,
            read: verdict?.kind === "player" ? (options.read === undefined ? READ_A : options.read) : null,
        });
        this.reports.push(...step.reports);
        this.withdrawn.push(...step.withdrawn);
        this.last = step;
        return step;
    }

    watch(address: ReelAddress, seconds: number, read: ReelRead = READ_A, source = "blob:a"): void {
        for (let tick = 0; tick < seconds; tick++) this.step(address, PLAYER, { read, source });
    }

    total(): number {
        return this.reports.reduce((sum, report) => sum + report.seconds, 0);
    }
}

describe("a viewing", () => {
    test("a reel scrolled past leaves nothing", () => {
        const drive = new Drive();
        drive.watch(A, MIN_WATCH_SECONDS - 1);
        drive.step(B, PLAYER, { read: READ_B, source: "blob:b" });
        expect(drive.reports).toEqual([]);
    });

    test("a reel really watched is reported once it passes the minimum", () => {
        const drive = new Drive();
        drive.watch(A, MIN_WATCH_SECONDS + 2);
        expect(drive.reports).toHaveLength(1);
        expect(drive.reports[0]).toMatchObject({ reelId: A.reelId, newViewing: true, read: READ_A });
    });

    test("nothing goes out before the reel's words have been read", () => {
        const drive = new Drive();
        for (let tick = 0; tick < 10; tick++) drive.step(A, PLAYER, { read: null });
        expect(drive.reports).toEqual([]);
    });

    test("long watches report as they go, without double-counting", () => {
        const drive = new Drive();
        drive.watch(A, REPORT_EVERY_SECONDS * 3);
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.length).toBeGreaterThanOrEqual(3);
        expect(drive.reports.filter((report) => report.newViewing)).toHaveLength(1);
        expect(drive.total()).toBeCloseTo(REPORT_EVERY_SECONDS * 3 - 1, 5);
    });

    test("the video id is the boundary", () => {
        const drive = new Drive();
        drive.watch(A, 6);
        drive.step(B, PLAYER, { read: READ_B, source: "blob:b" });
        const forA = drive.reports.filter((report) => report.reelId === A.reelId);
        expect(forA.at(-1)?.read.caption).toBe("first caption");
        drive.watch(B, 6, READ_B, "blob:b");
        expect(drive.reports.some((report) => report.reelId === B.reelId)).toBe(true);
    });

    test("leaving reports what's left", () => {
        const drive = new Drive();
        drive.watch(A, 6);
        drive.step(null, null);
        expect(drive.last?.status.state).toBe("idle");
        expect(drive.total()).toBeCloseTo(5, 5);
    });

    test("a pause isn't a second viewing", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        for (let tick = 0; tick < 5; tick++) {
            drive.position -= 1;
            expect(drive.step(A, PLAYER, { sample: { paused: true } }).status.state).toBe("waiting");
        }
        drive.watch(A, 5);
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.filter((report) => report.newViewing)).toHaveLength(1);
        expect(new Set(drive.reports.map((report) => report.reelId)).size).toBe(1);
    });

    test("hiding the tab reports the time so far and isn't a second viewing", () => {
        const drive = new Drive();
        drive.watch(A, 8);
        const flushed = drive.tracker.flush(drive.at);
        expect(flushed).toHaveLength(1);
        expect(flushed[0]?.newViewing).toBe(false);
        expect(drive.tracker.flush(drive.at)).toEqual([]);
    });

    test("replays are reported", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        drive.position = 59;
        drive.step(A, PLAYER);
        drive.position = 0;
        drive.step(A, PLAYER);
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.reduce((sum, report) => sum + report.replays, 0)).toBe(1);
    });
});

describe("reading", () => {
    test("an expanded caption replaces a shorter one", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        drive.watch(A, 1, { ...READ_A, caption: "first caption, and the rest of it once expanded" });
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.at(-1)?.read.caption).toBe("first caption, and the rest of it once expanded");
    });

    test("a shorter text never replaces the caption", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        drive.watch(A, 5, { ...READ_A, caption: "menu" });
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.every((report) => report.read.caption === "first caption")).toBe(true);
    });

    test("the previous reel's words aren't credited to the next one", () => {
        const drive = new Drive();
        drive.watch(A, 6);
        // The page still shows A's words for the first ticks of B.
        drive.step(B, PLAYER, { read: READ_A, source: "blob:b" });
        drive.step(B, PLAYER, { read: READ_A, source: "blob:b" });
        drive.watch(B, 6, READ_B, "blob:b");
        const forB = drive.reports.filter((report) => report.reelId === B.reelId);
        expect(forB.length).toBeGreaterThan(0);
        expect(forB.every((report) => report.read.creator === "@b")).toBe(true);
    });

    test("two reels with the same words are both kept", () => {
        const drive = new Drive();
        drive.watch(A, 6);
        drive.watch(B, 6, READ_A, "blob:b");
        expect(drive.reports.some((report) => report.reelId === B.reelId)).toBe(true);
    });

    test("an empty read is no read", () => {
        const drive = new Drive();
        for (let tick = 0; tick < 6; tick++) {
            drive.step(A, PLAYER, { read: { creator: "", caption: "", hashtags: [], music: "" } });
        }
        expect(drive.reports).toEqual([]);
    });
});

describe("refusals", () => {
    const COMMENTS: Verdict = { kind: "refused", refusal: "comments" };

    test("a refusal stops the clock and says why", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        const before = drive.reports.length;
        const step = drive.step(A, COMMENTS);
        expect(step.status).toMatchObject({ state: "held", refusal: "comments" });
        for (let tick = 0; tick < 20; tick++) drive.step(A, COMMENTS);
        drive.step(A, PLAYER);
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.length).toBeLessThanOrEqual(before + 1);
        expect(drive.total()).toBeLessThanOrEqual(5);
    });

    test("capture resumes on the same memory when the refusal ends", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        drive.step(A, COMMENTS);
        drive.watch(A, 5);
        drive.tracker.finish(drive.at).forEach((report) => drive.reports.push(report));
        expect(drive.reports.filter((report) => report.newViewing)).toHaveLength(1);
    });
});

describe("ads", () => {
    const AD: Verdict = { kind: "ad" };

    test("an ad is never reported", () => {
        const drive = new Drive();
        for (let tick = 0; tick < 10; tick++) expect(drive.step(A, AD).status.state).toBe("ad");
        drive.step(B, PLAYER, { read: READ_B, source: "blob:b" });
        expect(drive.reports.filter((report) => report.reelId === A.reelId)).toEqual([]);
    });

    test("a reel found to be an ad after it was reported is taken back", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        expect(drive.reports).toHaveLength(1);
        drive.step(A, AD);
        expect(drive.withdrawn).toEqual([A.reelId]);
    });

    test("a reel stored by an earlier viewing is taken back when it shows as an ad", () => {
        const drive = new Drive();
        drive.step(A, AD);
        drive.step(A, AD);
        expect(drive.withdrawn).toEqual([A.reelId]);
    });

    test("once an ad, always an ad for this viewing", () => {
        const drive = new Drive();
        drive.step(A, AD);
        drive.watch(A, 10);
        expect(drive.last?.status.state).toBe("ad");
        expect(drive.reports).toEqual([]);
    });

    test("another video on the same address isn't credited to the reel", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        const reported = drive.total();
        for (let tick = 0; tick < 10; tick++) {
            const step = drive.step(A, PLAYER, { source: "blob:ad", read: { ...READ_B, caption: "buy this thing" } });
            expect(step.status).toMatchObject({ state: "held", refusal: "item-changed" });
        }
        const rest = drive.tracker.finish(drive.at);
        expect(rest.every((report) => report.read.caption === "first caption")).toBe(true);
        expect(drive.total()).toBe(reported);
    });

    test("the reel picks up again when its own video comes back", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        drive.step(A, PLAYER, { source: "blob:ad" });
        expect(drive.step(A, PLAYER).status.state).toBe("watching");
    });

    test("a shared player still on the last video when a reel begins doesn't stop it", () => {
        const drive = new Drive();
        drive.watch(A, 6, READ_A, "blob:a");
        // B's first tick still shows A's source.
        drive.step(B, PLAYER, { read: null, source: "blob:a" });
        drive.watch(B, 6, READ_B, "blob:b");
        expect(drive.reports.some((report) => report.reelId === B.reelId)).toBe(true);
    });
});

describe("an unknown page", () => {
    const UNKNOWN: Verdict = { kind: "unknown" };

    test("is given time to load before it counts as changed", () => {
        const drive = new Drive();
        expect(drive.step(A, UNKNOWN).status.state).toBe("waiting");
        for (let tick = 0; tick < UNKNOWN_GRACE_MS / 1000 - 2; tick++) drive.step(A, UNKNOWN);
        expect(drive.last?.status.state).toBe("waiting");
    });

    test("then says the site changed, and captures nothing", () => {
        const drive = new Drive();
        for (let tick = 0; tick <= UNKNOWN_GRACE_MS / 1000; tick++) drive.step(A, UNKNOWN);
        expect(drive.last?.status.state).toBe("changed");
        expect(drive.reports).toEqual([]);
    });

    test("recovers as soon as the page makes sense again", () => {
        const drive = new Drive();
        for (let tick = 0; tick <= UNKNOWN_GRACE_MS / 1000; tick++) drive.step(A, UNKNOWN);
        expect(drive.step(A, PLAYER).status.state).not.toBe("changed");
    });

    test("a tab that isn't on screen never counts as a changed site", () => {
        const drive = new Drive();
        for (let tick = 0; tick < 3; tick++) drive.step(A, UNKNOWN);
        for (let tick = 0; tick <= UNKNOWN_GRACE_MS / 1000 + 5; tick++) {
            expect(drive.step(A, { kind: "hidden" }).status.state).toBe("waiting");
        }
        expect(drive.step(A, UNKNOWN).status.state).toBe("waiting");
    });

    test("a hidden tab adds no time and reads nothing", () => {
        const drive = new Drive();
        drive.watch(A, 5);
        const reported = drive.total();
        for (let tick = 0; tick < 30; tick++) drive.step(A, { kind: "hidden" });
        expect(drive.total()).toBe(reported);
    });

    test("a player without a sample holds the clock", () => {
        const drive = new Drive();
        drive.watch(A, 2);
        expect(drive.step(A, PLAYER, { noSample: true }).status.state).toBe("waiting");
    });
});
