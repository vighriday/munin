// What the person has allowed. Everything starts off, and anything malformed reads as off.

import type { Platform } from "./capture/address.ts";

export interface CaptureSettings {
    readonly sites: Readonly<Record<Platform, boolean>>;
    readonly paused: boolean;
}

/** The `chrome.storage.local` key the settings live under. */
export const SETTINGS_KEY = "captureSettings";

export const DEFAULT_SETTINGS: CaptureSettings = Object.freeze({
    sites: Object.freeze({ youtube: false, instagram: false }),
    paused: false,
});

export function normalizeSettings(value: unknown): CaptureSettings {
    if (typeof value !== "object" || value === null) return DEFAULT_SETTINGS;
    const { sites, paused } = value as { sites?: unknown; paused?: unknown };
    const saved = typeof sites === "object" && sites !== null ? (sites as Partial<Record<Platform, unknown>>) : {};
    return {
        sites: { youtube: saved.youtube === true, instagram: saved.instagram === true },
        // Fails toward not capturing.
        paused: paused !== false,
    };
}

/** Whether capture may run on this platform right now. */
export function mayCapture(settings: CaptureSettings, platform: Platform): boolean {
    return !settings.paused && settings.sites[platform];
}

/** Whether any site is switched on, paused or not. */
export function anySiteOn(settings: CaptureSettings): boolean {
    return settings.sites.youtube || settings.sites.instagram;
}
