// The extension's service worker. Listeners are registered synchronously at the top level, as MV3 requires, so that the
// browser can wake the worker for them.

import { MemoryStore, type ReelWriter } from "@munin/memory";
import { PLATFORM_ORIGIN, PLATFORMS, REEL_URL_PATTERNS } from "../capture/address.ts";
import type { TabStatus } from "../messages.ts";
import { normalizeSettings, SETTINGS_KEY, type CaptureSettings } from "../settings.ts";
import { CaptureController, type OpenTab } from "./controller.ts";

const BADGE_BACKGROUND = "#18191B";
const BADGE_TEXT = "#FFFFFF";
const STATUS_PREFIX = "status:";
const LAST_REEL_PREFIX = "last:";

let writer: Promise<ReelWriter> | null = null;

function openWriter(): Promise<ReelWriter> {
    writer ??= MemoryStore.openWriter().catch((error: unknown) => {
        writer = null;
        throw error;
    });
    return writer;
}

async function readSettings(): Promise<CaptureSettings> {
    const stored = await chrome.storage.local.get(SETTINGS_KEY);
    return normalizeSettings(stored[SETTINGS_KEY]);
}

async function reelTabs(): Promise<readonly OpenTab[]> {
    const tabs = await chrome.tabs.query({ url: [...REEL_URL_PATTERNS] });
    return tabs.flatMap((tab) =>
        tab.id === undefined || tab.url === undefined ? [] : [{ id: tab.id, url: tab.url, incognito: tab.incognito }],
    );
}

const channel = new BroadcastChannel("munin-app");

const controller = new CaptureController({
    extensionId: chrome.runtime.id,
    settings: readSettings,
    reelTabs,
    async statuses() {
        const all = await chrome.storage.session.get(null);
        return Object.entries(all).flatMap(([key, value]) =>
            key.startsWith(STATUS_PREFIX)
                ? [{ tabId: Number(key.slice(STATUS_PREFIX.length)), status: value as TabStatus }]
                : [],
        );
    },
    async inject(tabId) {
        await chrome.scripting.executeScript({ target: { tabId }, files: ["capture.js"] });
    },
    async setBadge(tabId, text) {
        await chrome.action.setBadgeText({ tabId, text });
    },
    async setStatus(tabId, status) {
        const key = `${STATUS_PREFIX}${String(tabId)}`;
        if (status === null) await chrome.storage.session.remove(key);
        else await chrome.storage.session.set({ [key]: status });
    },
    async lastReel(tabId) {
        const key = `${LAST_REEL_PREFIX}${String(tabId)}`;
        const stored = await chrome.storage.session.get(key);
        const value = stored[key];
        return typeof value === "string" ? value : null;
    },
    async rememberReel(tabId, reelId) {
        const key = `${LAST_REEL_PREFIX}${String(tabId)}`;
        if (reelId === null) await chrome.storage.session.remove(key);
        else await chrome.storage.session.set({ [key]: reelId });
    },
    async updateReel(id, change) {
        return (await openWriter()).updateReel(id, change);
    },
    async reopenStore() {
        const current = writer;
        writer = null;
        if (current !== null) (await current.catch(() => null))?.close();
        await openWriter();
    },
    announce(reelId) {
        channel.postMessage({ type: "reel-changed", id: reelId });
    },
});

void chrome.action.setBadgeBackgroundColor({ color: BADGE_BACKGROUND });
void chrome.action.setBadgeTextColor({ color: BADGE_TEXT });
void chrome.sidePanel.setPanelBehavior({ openPanelOnActionClick: true });

chrome.runtime.onInstalled.addListener(() => {
    void controller.settingsChanged();
});

chrome.runtime.onStartup.addListener(() => {
    void controller.settingsChanged();
});

chrome.tabs.onUpdated.addListener((tabId, change, tab) => {
    if (change.url === undefined && change.status !== "complete") return;
    // Without the site's permission the browser doesn't say where the tab is, and nothing happens.
    const url = change.url ?? tab.url;
    if (url === undefined) return;
    void controller.tabChanged({ id: tabId, url, incognito: tab.incognito });
});

chrome.tabs.onRemoved.addListener((tabId) => {
    void controller.tabClosed(tabId);
});

chrome.storage.onChanged.addListener((changes, area) => {
    if (area === "local" && SETTINGS_KEY in changes) void controller.settingsChanged();
});

// If the person takes a site's access away in Chrome's own settings, that site's switch turns off.
chrome.permissions.onRemoved.addListener((removed) => {
    void (async () => {
        const settings = await readSettings();
        const sites = { ...settings.sites };
        for (const platform of PLATFORMS) {
            const origins = [PLATFORM_ORIGIN[platform]];
            // A quick off and on again has already been granted back by the time this runs.
            if (
                removed.origins?.includes(origins[0] ?? "") === true &&
                !(await chrome.permissions.contains({ origins }))
            ) {
                sites[platform] = false;
            }
        }
        await chrome.storage.local.set({ [SETTINGS_KEY]: { ...settings, sites } });
    })();
});

chrome.runtime.onMessage.addListener((message: unknown, sender, respond: (reply: { ok: boolean }) => void) => {
    controller
        .receive(message, {
            extensionId: sender.id,
            tabId: sender.tab?.id,
            frameId: sender.frameId,
            incognito: sender.tab?.incognito,
            url: sender.url,
        })
        .then(
            () => {
                respond({ ok: true });
            },
            () => {
                respond({ ok: false });
            },
        );
    return true;
});
