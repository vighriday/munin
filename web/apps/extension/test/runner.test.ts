import { describe, expect, test, vi } from "vitest";
import { clip, CaptureRunner } from "../src/capture/runner.ts";
import type { PageView } from "../src/capture/page.ts";
import type { ContentMessage, WatchReport } from "../src/messages.ts";
import { pageFrom, REEL_URL, reelHtml, SHORT_URL, shortHtml } from "./fixtures.ts";

/** Makes a fixture's video behave as if it's playing, moving one second per tick. */
function setPlaying(page: PageView, clock: { position: number }, source = "blob:video"): void {
    for (const video of page.document.querySelectorAll("video")) {
        Object.defineProperty(video, "paused", { get: () => false });
        Object.defineProperty(video, "ended", { get: () => false });
        Object.defineProperty(video, "readyState", { get: () => 4 });
        Object.defineProperty(video, "duration", { get: () => 60 });
        Object.defineProperty(video, "currentSrc", { get: () => source });
        Object.defineProperty(video, "currentTime", { get: () => clock.position });
    }
    Object.defineProperty(page.document, "visibilityState", { get: () => "visible", configurable: true });
}

function harness(page: PageView, url: string) {
    const clock = { position: 0, now: 1_000_000, url };
    setPlaying(page, clock);
    const sent: ContentMessage[] = [];
    const runner = new CaptureRunner({
        page,
        href: () => clock.url,
        now: () => clock.now,
        send: (message) => {
            sent.push(message);
            return Promise.resolve();
        },
    });
    const ticks = async (count: number): Promise<void> => {
        for (let tick = 0; tick < count; tick++) {
            clock.now += 1000;
            clock.position += 1;
            runner.tick();
            await Promise.resolve();
        }
    };
    const reports = (): WatchReport[] =>
        sent.flatMap((message) => (message.type === "munin/report" ? [message.report] : []));
    const statuses = (): string[] =>
        sent.flatMap((message) => (message.type === "munin/status" ? [message.status.state] : []));
    return { clock, runner, sent, ticks, reports, statuses };
}

describe("the capture loop", () => {
    test("reads a Short and reports it", async () => {
        const { ticks, reports, statuses } = harness(pageFrom(shortHtml()), SHORT_URL);
        await ticks(6);
        expect(statuses()).toContain("watching");
        expect(reports()[0]).toMatchObject({
            reelId: "yt:abcDEF12345",
            platform: "youtube",
            read: { creator: "@homecook", caption: "Best dal in ten minutes #dal" },
        });
    });

    test("reads a reel and reports it", async () => {
        const { ticks, reports } = harness(pageFrom(reelHtml(), REEL_URL), REEL_URL);
        await ticks(6);
        expect(reports()[0]).toMatchObject({ reelId: "ig:CxYzAbC12_d", read: { creator: "ravi.cooks" } });
    });

    test("stops, and reads nothing more, the moment the page leaves the allowlist", async () => {
        const page = pageFrom(shortHtml());
        const { clock, runner, ticks, reports, statuses } = harness(page, SHORT_URL);
        await ticks(6);
        const before = reports().length;
        clock.url = "https://www.youtube.com/watch?v=abcDEF12345";
        clock.now += 1000;
        const queried = vi.spyOn(page.document, "querySelectorAll");
        expect(runner.tick()).toBe(false);
        await Promise.resolve();
        expect(queried).not.toHaveBeenCalled();
        expect(reports().length).toBeGreaterThanOrEqual(before);
        expect(statuses().at(-1)).toBe("idle");
    });

    test("holds off while comments are open", async () => {
        const page = pageFrom(
            shortHtml({
                page: `<ytd-engagement-panel-section-list-renderer target-id="engagement-panel-comments-section"
                         visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"></ytd-engagement-panel-section-list-renderer>`,
            }),
        );
        const { ticks, reports, sent } = harness(page, SHORT_URL);
        await ticks(10);
        expect(reports()).toEqual([]);
        expect(sent[0]).toMatchObject({ type: "munin/status", status: { state: "held", refusal: "comments" } });
    });

    test("an ad is never reported", async () => {
        const page = pageFrom(shortHtml({ playerClass: "html5-video-player ad-showing" }));
        const { ticks, reports, statuses } = harness(page, SHORT_URL);
        await ticks(10);
        expect(reports()).toEqual([]);
        expect(statuses()).toContain("ad");
    });

    test("a menu over the page doesn't replace what was read, and the clock keeps running", async () => {
        const page = pageFrom(shortHtml());
        const { ticks, reports, runner } = harness(page, SHORT_URL);
        await ticks(5);
        const menu = page.document.createElement("div");
        menu.setAttribute("role", "menu");
        menu.textContent = "Report this video and a great many other things you might want to do with it";
        page.document.body.append(menu);
        const title = page.document.querySelector("h2 span");
        if (title !== null) title.textContent = "Report this video and a great many other things you could do";
        await ticks(5);
        runner.flush();
        await Promise.resolve();
        expect(reports().every((report) => report.read.caption === "Best dal in ten minutes #dal")).toBe(true);
        expect(reports().reduce((sum, report) => sum + report.seconds, 0)).toBeGreaterThan(5);
    });

    test("a page that throws while being read counts as unknown, not as a crash", async () => {
        const page = pageFrom(shortHtml());
        const { ticks, statuses } = harness(page, SHORT_URL);
        vi.spyOn(page.document, "querySelectorAll").mockImplementation(() => {
            throw new Error("the page changed under us");
        });
        await ticks(12);
        expect(statuses().at(-1)).toBe("changed");
    });

    test("a hidden tab isn't read at all", async () => {
        const page = pageFrom(shortHtml());
        const { ticks, reports } = harness(page, SHORT_URL);
        await ticks(1);
        Object.defineProperty(page.document, "visibilityState", { get: () => "hidden", configurable: true });
        const queried = vi.spyOn(page.document, "querySelectorAll");
        await ticks(10);
        expect(queried).not.toHaveBeenCalled();
        expect(reports()).toEqual([]);
    });

    test("what couldn't be delivered is sent again", async () => {
        const page = pageFrom(shortHtml());
        const clock = { position: 0, now: 1_000_000 };
        setPlaying(page, clock);
        let online = false;
        const delivered: WatchReport[] = [];
        const runner = new CaptureRunner({
            page,
            href: () => SHORT_URL,
            now: () => clock.now,
            send: (message) => {
                if (!online) return Promise.reject(new Error("the worker is restarting"));
                if (message.type === "munin/report") delivered.push(message.report);
                return Promise.resolve();
            },
        });
        const tick = async (): Promise<void> => {
            clock.now += 1000;
            clock.position += 1;
            runner.tick();
            await new Promise((resolve) => setTimeout(resolve, 0));
        };
        for (let index = 0; index < 6; index++) await tick();
        expect(delivered).toEqual([]);
        online = true;
        await tick();
        expect(delivered).toHaveLength(1);
        expect(delivered[0]?.newViewing).toBe(true);
    });
});

describe("clipping", () => {
    test("leaves short text alone", () => {
        expect(clip("hello", 10)).toBe("hello");
    });

    test("cuts to length", () => {
        expect(clip("hello world", 5)).toBe("hello");
    });

    test("never splits a surrogate pair", () => {
        expect(clip("ab😀cd", 3)).toBe("ab");
    });
});
