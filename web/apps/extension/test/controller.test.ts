import type { Reel } from "@munin/memory";
import { describe, expect, test, vi } from "vitest";
import {
    badgeFor,
    CaptureController,
    type ControllerPorts,
    type MessageSender,
    type OpenTab,
} from "../src/background/controller.ts";
import type { ContentMessage, TabStatus, WatchReport } from "../src/messages.ts";
import { DEFAULT_SETTINGS, type CaptureSettings } from "../src/settings.ts";

const SHORT = "https://www.youtube.com/shorts/abcDEF12345";
const REEL = "https://www.instagram.com/reels/CxYzAbC12_d/";
const ON: CaptureSettings = { sites: { youtube: true, instagram: true }, paused: false };

function fakePorts(start: CaptureSettings = ON) {
    const state = {
        settings: start,
        reels: new Map<string, Reel>(),
        tabs: [] as OpenTab[],
        statuses: new Map<number, TabStatus>(),
        badges: new Map<number, string>(),
        last: new Map<number, string>(),
        failNextWrite: false,
    };
    const inject = vi.fn<(tabId: number) => Promise<void>>(() => Promise.resolve());
    const announce = vi.fn<(id: string) => void>();
    const reopenStore = vi.fn(() => Promise.resolve());
    const ports: ControllerPorts = {
        extensionId: "munin",
        settings: () => Promise.resolve(state.settings),
        reelTabs: () => Promise.resolve(state.tabs),
        statuses: () => Promise.resolve([...state.statuses].map(([tabId, status]) => ({ tabId, status }))),
        inject,
        setBadge(tabId, text) {
            state.badges.set(tabId, text);
            return Promise.resolve();
        },
        setStatus(tabId, status) {
            if (status === null) state.statuses.delete(tabId);
            else state.statuses.set(tabId, status);
            return Promise.resolve();
        },
        lastReel: (tabId) => Promise.resolve(state.last.get(tabId) ?? null),
        rememberReel(tabId, reelId) {
            if (reelId === null) state.last.delete(tabId);
            else state.last.set(tabId, reelId);
            return Promise.resolve();
        },
        updateReel(id, change) {
            if (state.failNextWrite) {
                state.failNextWrite = false;
                return Promise.reject(new DOMException("closed", "InvalidStateError"));
            }
            const next = change(state.reels.get(id) ?? null);
            if (next === null) state.reels.delete(id);
            else state.reels.set(id, next);
            return Promise.resolve(next);
        },
        reopenStore,
        announce,
    };
    return { ports, state, inject, announce, reopenStore, controller: new CaptureController(ports) };
}

function sender(overrides: Partial<MessageSender> = {}): MessageSender {
    return { extensionId: "munin", tabId: 7, frameId: 0, incognito: false, url: SHORT, ...overrides };
}

function report(overrides: Partial<WatchReport> = {}): WatchReport {
    return {
        reelId: "yt:abcDEF12345",
        platform: "youtube",
        seconds: 5,
        replays: 0,
        durationSeconds: 30,
        newViewing: true,
        read: { creator: "@homecook", caption: "Best dal", hashtags: [], music: "" },
        at: 1000,
        ...overrides,
    };
}

const reportMessage = (overrides?: Partial<WatchReport>): ContentMessage => ({
    type: "munin/report",
    report: report(overrides),
});

const WATCHING: TabStatus = { state: "watching", platform: "youtube", refusal: null, reelId: "yt:abcDEF12345" };

describe("injection", () => {
    test("happens on an allowlisted page with the site on", async () => {
        const { controller, inject } = fakePorts();
        await controller.tabChanged({ id: 1, url: SHORT, incognito: false });
        await controller.tabChanged({ id: 2, url: REEL, incognito: false });
        expect(inject.mock.calls.map(([tabId]) => tabId)).toEqual([1, 2]);
    });

    test.each([
        "https://www.instagram.com/direct/inbox/",
        "https://www.instagram.com/stories/someone/123/",
        "https://www.instagram.com/",
        "https://www.instagram.com/explore/",
        "https://www.instagram.com/someone/",
        "https://www.youtube.com/watch?v=abcDEF12345",
        "https://www.youtube.com/",
        "https://example.com/shorts/abcDEF12345",
    ])("never on %s", async (url) => {
        const { controller, inject } = fakePorts();
        await controller.tabChanged({ id: 1, url, incognito: false });
        expect(inject).not.toHaveBeenCalled();
    });

    test("never in a private window", async () => {
        const { controller, inject } = fakePorts();
        await controller.tabChanged({ id: 1, url: SHORT, incognito: true });
        expect(inject).not.toHaveBeenCalled();
    });

    test("not until the person turns capture on", async () => {
        const { controller, inject } = fakePorts(DEFAULT_SETTINGS);
        await controller.tabChanged({ id: 1, url: SHORT, incognito: false });
        expect(inject).not.toHaveBeenCalled();
    });

    test("per site", async () => {
        const { controller, inject } = fakePorts({ sites: { youtube: true, instagram: false }, paused: false });
        await controller.tabChanged({ id: 1, url: REEL, incognito: false });
        expect(inject).not.toHaveBeenCalled();
        await controller.tabChanged({ id: 2, url: SHORT, incognito: false });
        expect(inject).toHaveBeenCalledTimes(1);
    });

    test("not while paused", async () => {
        const { controller, inject } = fakePorts({ ...ON, paused: true });
        await controller.tabChanged({ id: 1, url: SHORT, incognito: false });
        expect(inject).not.toHaveBeenCalled();
    });

    test("a tab that fails to inject doesn't throw", async () => {
        const { controller, inject } = fakePorts();
        inject.mockRejectedValueOnce(new Error("cannot access"));
        await expect(controller.tabChanged({ id: 1, url: SHORT, incognito: false })).resolves.toBeUndefined();
    });

    test("leaving a reel clears the badge", async () => {
        const { controller, state } = fakePorts();
        await controller.receive({ type: "munin/status", status: WATCHING }, sender());
        expect(state.badges.get(7)).toBe("REC");
        await controller.tabChanged({ id: 7, url: "https://www.youtube.com/", incognito: false });
        expect(state.badges.get(7)).toBe("");
        expect(state.statuses.has(7)).toBe(false);
    });

    test("turning a site on starts capture in tabs already open", async () => {
        const { controller, state, inject } = fakePorts(DEFAULT_SETTINGS);
        state.tabs = [{ id: 3, url: SHORT, incognito: false }];
        await controller.settingsChanged();
        expect(inject).not.toHaveBeenCalled();
        state.settings = ON;
        await controller.settingsChanged();
        expect(inject).toHaveBeenCalledWith(3);
    });

    test("turning a site off clears its tabs' badges", async () => {
        const { controller, state } = fakePorts();
        await controller.receive({ type: "munin/status", status: WATCHING }, sender());
        state.settings = { sites: { youtube: false, instagram: true }, paused: false };
        await controller.settingsChanged();
        expect(state.badges.get(7)).toBe("");
        expect(state.statuses.size).toBe(0);
    });
});

describe("reports", () => {
    test("are stored and announced", async () => {
        const { controller, state, announce } = fakePorts();
        await controller.receive(reportMessage(), sender());
        expect(state.reels.get("yt:abcDEF12345")?.dwellSeconds).toBe(5);
        expect(announce).toHaveBeenCalledWith("yt:abcDEF12345");
    });

    test.each<[string, Partial<MessageSender>]>([
        ["another extension", { extensionId: "someone-else" }],
        ["no tab", { tabId: undefined }],
        ["a private window", { incognito: true }],
        ["a sub-frame", { frameId: 3 }],
        ["a page on the wrong site", { url: REEL }],
        ["a page on another host", { url: "https://example.com/shorts/abcDEF12345" }],
        ["no address", { url: undefined }],
    ])("are ignored from %s", async (_name, from) => {
        const { controller, state } = fakePorts();
        await controller.receive(reportMessage(), sender(from));
        expect(state.reels.size).toBe(0);
    });

    test("are ignored when malformed", async () => {
        const { controller, state } = fakePorts();
        for (const bad of [
            null,
            "report",
            { type: "munin/report" },
            { type: "munin/report", report: { ...report(), seconds: -1 } },
            { type: "munin/report", report: { ...report(), seconds: 1e9 } },
            { type: "munin/report", report: { ...report(), reelId: "../../etc" } },
            { type: "munin/report", report: { ...report(), platform: "tiktok" } },
            { type: "munin/report", report: { ...report(), reelId: "ig:CxYzAbC12_d" } },
            { type: "munin/report", report: { ...report(), read: { creator: 1 } } },
            { type: "something-else" },
        ]) {
            await controller.receive(bad, sender());
        }
        expect(state.reels.size).toBe(0);
    });

    test("are dropped once the person pauses", async () => {
        const { controller, state } = fakePorts({ ...ON, paused: true });
        await controller.receive(reportMessage(), sender());
        expect(state.reels.size).toBe(0);
    });

    test("are dropped for a site that's off", async () => {
        const { controller, state } = fakePorts({ sites: { youtube: false, instagram: true }, paused: false });
        await controller.receive(reportMessage(), sender());
        expect(state.reels.size).toBe(0);
    });

    test("for an excluded reel store nothing", async () => {
        const { controller, state } = fakePorts();
        const read = {
            creator: "@x",
            caption: "my 8 year old daughter's first day at school",
            hashtags: [],
            music: "",
        };
        await controller.receive(reportMessage({ read }), sender());
        expect(state.reels.size).toBe(0);
    });

    test("for a reel that turns out excluded erase it", async () => {
        const { controller, state } = fakePorts();
        await controller.receive(reportMessage(), sender());
        const read = {
            creator: "@homecook",
            caption: "Best dal, as made by my 8 year old daughter on her first day at school",
            hashtags: [],
            music: "",
        };
        await controller.receive(reportMessage({ read, newViewing: false }), sender());
        expect(state.reels.size).toBe(0);
    });

    test("the same viewing resumed in one tab isn't a rewatch", async () => {
        const { controller, state } = fakePorts();
        await controller.receive(reportMessage(), sender());
        await controller.receive(reportMessage(), sender());
        expect(state.reels.get("yt:abcDEF12345")?.rewatched).toBe(false);
    });

    test("coming back after another reel is a rewatch", async () => {
        const { controller, state } = fakePorts();
        await controller.receive(reportMessage(), sender());
        await controller.receive(reportMessage({ reelId: "yt:zzzDEF12345" }), sender());
        await controller.receive(reportMessage(), sender());
        expect(state.reels.get("yt:abcDEF12345")?.rewatched).toBe(true);
        expect(state.reels.get("yt:abcDEF12345")?.dwellSeconds).toBe(10);
    });

    test("a closed connection is reopened and the write retried", async () => {
        const { controller, state, reopenStore } = fakePorts();
        state.failNextWrite = true;
        await controller.receive(reportMessage(), sender());
        expect(reopenStore).toHaveBeenCalledTimes(1);
        expect(state.reels.size).toBe(1);
    });

    test("a write that fails because capture was turned off isn't retried", async () => {
        const { state, reopenStore, ports } = fakePorts();
        state.failNextWrite = true;
        let calls = 0;
        const off = new CaptureController({
            ...ports,
            settings: () => {
                calls++;
                return Promise.resolve(calls === 1 ? ON : DEFAULT_SETTINGS);
            },
        });
        await off.receive(reportMessage(), sender());
        expect(reopenStore).not.toHaveBeenCalled();
        expect(state.reels.size).toBe(0);
    });

    test("a write that still fails rejects, so that the report is sent again", async () => {
        const { state, ports } = fakePorts();
        const failing = new CaptureController({
            ...ports,
            updateReel: () => Promise.reject(new Error("disk full")),
        });
        await expect(failing.receive(reportMessage(), sender())).rejects.toThrow("disk full");
        expect(state.reels.size).toBe(0);
    });
});

describe("withdrawals", () => {
    test("remove the reel", async () => {
        const { controller, state, announce } = fakePorts();
        await controller.receive(reportMessage(), sender());
        await controller.receive({ type: "munin/withdraw", reelId: "yt:abcDEF12345" }, sender());
        expect(state.reels.size).toBe(0);
        expect(announce).toHaveBeenCalledTimes(2);
    });

    test("from the wrong site are ignored", async () => {
        const { controller, state } = fakePorts();
        await controller.receive(reportMessage(), sender());
        await controller.receive({ type: "munin/withdraw", reelId: "yt:abcDEF12345" }, sender({ url: REEL }));
        expect(state.reels.size).toBe(1);
    });
});

describe("the badge", () => {
    test.each<[TabStatus["state"], string]>([
        ["watching", "REC"],
        ["waiting", "REC"],
        ["changed", "!"],
        ["held", ""],
        ["ad", ""],
        ["idle", ""],
    ])("%s shows %j", (state, badge) => {
        expect(badgeFor({ state, platform: "youtube", refusal: null, reelId: null })).toBe(badge);
    });

    test("is off with no status", () => {
        expect(badgeFor(null)).toBe("");
    });

    test("follows the capture script's status", async () => {
        const { controller, state } = fakePorts();
        await controller.receive({ type: "munin/status", status: WATCHING }, sender());
        expect(state.badges.get(7)).toBe("REC");
        await controller.receive(
            { type: "munin/status", status: { state: "idle", platform: null, refusal: null, reelId: null } },
            sender(),
        );
        expect(state.badges.get(7)).toBe("");
    });

    test("isn't shown once capture is off", async () => {
        const { controller, state } = fakePorts({ ...ON, paused: true });
        await controller.receive({ type: "munin/status", status: WATCHING }, sender());
        expect(state.badges.get(7)).toBe("");
        expect(state.statuses.size).toBe(0);
    });

    test("can't be set for another site", async () => {
        const { controller, state } = fakePorts();
        await controller.receive({ type: "munin/status", status: WATCHING }, sender({ url: REEL }));
        expect(state.badges.has(7)).toBe(false);
    });

    test("a closed tab forgets its status", async () => {
        const { controller, state } = fakePorts();
        await controller.receive({ type: "munin/status", status: WATCHING }, sender());
        await controller.receive(reportMessage(), sender());
        await controller.tabClosed(7);
        expect(state.statuses.has(7)).toBe(false);
        expect(state.last.has(7)).toBe(false);
    });
});
