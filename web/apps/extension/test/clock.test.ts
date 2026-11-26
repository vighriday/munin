import { describe, expect, test } from "vitest";
import { holdClock, looped, NEW_CLOCK, tickClock, type PlayerSample, type WatchClock } from "../src/capture/clock.ts";

function sample(at: number, position: number, overrides: Partial<PlayerSample> = {}): PlayerSample {
    return {
        at,
        tabVisible: true,
        paused: false,
        ended: false,
        readyState: 4,
        position,
        duration: 30,
        source: "blob:a",
        ...overrides,
    };
}

function run(samples: readonly PlayerSample[], start: WatchClock = NEW_CLOCK): WatchClock {
    return samples.reduce(tickClock, start);
}

describe("watch time", () => {
    test("counts wall-clock time while the video plays", () => {
        const clock = run([sample(0, 0), sample(1000, 1), sample(2000, 2), sample(3000, 3)]);
        expect(clock.seconds).toBe(3);
        expect(clock.running).toBe(true);
    });

    test("counts real seconds at double speed, not video seconds", () => {
        const clock = run([sample(0, 0), sample(1000, 2), sample(2000, 4)]);
        expect(clock.seconds).toBe(2);
    });

    test("a pause stops the clock", () => {
        const clock = run([
            sample(0, 0),
            sample(1000, 1),
            sample(2000, 1, { paused: true }),
            sample(60_000, 1, { paused: true }),
        ]);
        expect(clock.seconds).toBe(1);
        expect(clock.running).toBe(false);
    });

    test("the time across a pause isn't counted when it resumes", () => {
        const clock = run([
            sample(0, 0),
            sample(1000, 1),
            sample(2000, 1, { paused: true }),
            sample(60_000, 1),
            sample(61_000, 2),
        ]);
        expect(clock.seconds).toBe(2);
    });

    test("a hidden tab stops the clock, even with the video still moving", () => {
        const clock = run([
            sample(0, 0),
            sample(1000, 1),
            sample(2000, 2, { tabVisible: false }),
            sample(3000, 3, { tabVisible: false }),
        ]);
        expect(clock.seconds).toBe(1);
    });

    test("the time while hidden isn't counted when the tab comes back", () => {
        const clock = run([
            sample(0, 0),
            sample(1000, 1),
            sample(2000, 2, { tabVisible: false }),
            sample(30_000, 20),
            sample(31_000, 21),
        ]);
        expect(clock.seconds).toBe(2);
    });

    test("buffering isn't watching", () => {
        const clock = run([sample(0, 5), sample(1000, 5.5), sample(2000, 5.5, { readyState: 2 })]);
        expect(clock.seconds).toBe(1);
    });

    test("a player reporting that it plays but not moving isn't watching", () => {
        const clock = run([sample(0, 5), sample(1000, 5), sample(2000, 5)]);
        expect(clock.seconds).toBe(0);
        expect(clock.running).toBe(false);
    });

    test("an ended video isn't watching", () => {
        const clock = run([sample(0, 29), sample(1000, 30), sample(2000, 30, { ended: true })]);
        expect(clock.seconds).toBe(1);
    });

    test("a laptop waking from sleep adds at most one tick", () => {
        const clock = run([sample(0, 0), sample(1000, 1), sample(3_600_000, 2)]);
        expect(clock.seconds).toBe(3);
    });

    test("holding the clock stops it across a refusal", () => {
        const held = holdClock(run([sample(0, 0), sample(1000, 1)]));
        const clock = run([sample(50_000, 2), sample(51_000, 3)], held);
        expect(clock.seconds).toBe(2);
    });
});

describe("replays", () => {
    test("a loop back to the start counts, and its time is kept", () => {
        const clock = run([sample(0, 28), sample(1000, 29.5), sample(2000, 0.5), sample(3000, 1.5)]);
        expect(clock.replays).toBe(1);
        expect(clock.seconds).toBe(3);
    });

    test("every loop counts", () => {
        const samples: PlayerSample[] = [];
        let at = 0;
        for (let loop = 0; loop < 3; loop++) {
            for (const position of [1, 4, 8, 9.6]) {
                samples.push(sample(at, position, { duration: 10 }));
                at += 1000;
            }
        }
        expect(run(samples).replays).toBe(2);
    });

    test("seeking back from the middle isn't a replay", () => {
        const clock = run([sample(0, 15), sample(1000, 16), sample(2000, 4), sample(3000, 5)]);
        expect(clock.replays).toBe(0);
    });

    test("a seek back adds no time of its own", () => {
        const clock = run([sample(0, 15), sample(1000, 16), sample(2000, 4)]);
        expect(clock.seconds).toBe(1);
    });

    test("a very short clip's loop is caught", () => {
        expect(looped(2.6, 0.4, 3)).toBe(true);
    });

    test("an unknown duration never reports a replay", () => {
        expect(looped(29, 1, Number.NaN)).toBe(false);
        expect(looped(29, 1, 0)).toBe(false);
        expect(looped(29, 1, Number.POSITIVE_INFINITY)).toBe(false);
    });
});
