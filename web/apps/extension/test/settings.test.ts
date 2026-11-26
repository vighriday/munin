import { describe, expect, test } from "vitest";
import { anySiteOn, DEFAULT_SETTINGS, mayCapture, normalizeSettings } from "../src/settings.ts";
import { captureLine, SITE_CHANGED } from "../src/panel/capture-card.tsx";
import type { TabStatus } from "../src/messages.ts";

describe("settings", () => {
    test("everything starts off", () => {
        expect(DEFAULT_SETTINGS.sites).toEqual({ youtube: false, instagram: false });
        expect(mayCapture(DEFAULT_SETTINGS, "youtube")).toBe(false);
        expect(mayCapture(DEFAULT_SETTINGS, "instagram")).toBe(false);
        expect(anySiteOn(DEFAULT_SETTINGS)).toBe(false);
    });

    test.each([undefined, null, 1, "on", [], { sites: "all" }, { sites: { youtube: "yes" }, paused: false }])(
        "%j reads as off",
        (value) => {
            const settings = normalizeSettings(value);
            expect(mayCapture(settings, "youtube")).toBe(false);
            expect(mayCapture(settings, "instagram")).toBe(false);
        },
    );

    test("a missing pause flag fails toward not capturing", () => {
        expect(normalizeSettings({ sites: { youtube: true } }).paused).toBe(true);
    });

    test("each site has its own switch, and pause covers both", () => {
        const on = normalizeSettings({ sites: { youtube: true, instagram: false }, paused: false });
        expect(mayCapture(on, "youtube")).toBe(true);
        expect(mayCapture(on, "instagram")).toBe(false);
        expect(mayCapture({ ...on, paused: true }, "youtube")).toBe(false);
    });
});

describe("what the panel says", () => {
    const ON = { sites: { youtube: true, instagram: true }, paused: false };
    const status = (state: TabStatus["state"], overrides: Partial<TabStatus> = {}): TabStatus => ({
        state,
        platform: "instagram",
        refusal: null,
        reelId: "ig:CxYzAbC12_d",
        ...overrides,
    });

    test("off, before anything is turned on", () => {
        expect(captureLine(DEFAULT_SETTINGS, null)).toMatch(/^Off\./u);
    });

    test("paused, whatever the tab was doing", () => {
        expect(captureLine({ ...ON, paused: true }, status("watching"))).toMatch(/^Paused\./u);
    });

    test("names what it's capturing", () => {
        expect(captureLine(ON, status("watching"))).toBe("Capturing this reel.");
        expect(captureLine(ON, status("watching", { platform: "youtube" }))).toBe("Capturing this Short.");
    });

    test("says the site changed, in those words", () => {
        expect(captureLine(ON, status("changed"))).toBe(SITE_CHANGED);
        expect(SITE_CHANGED).toBe("This site changed, capture is paused.");
    });

    test.each(["comments", "messages", "text-entry", "dialog", "item-changed"] as const)(
        "says why it's holding off for %s",
        (refusal) => {
            expect(captureLine(ON, status("held", { refusal }))).toMatch(/nothing is being read/u);
        },
    );

    test("says ads aren't stored", () => {
        expect(captureLine(ON, status("ad"))).toMatch(/never stored/u);
    });

    test("with nothing to capture here, says how to start", () => {
        expect(captureLine(ON, null)).toMatch(/Open a Short or a reel/u);
    });
});
