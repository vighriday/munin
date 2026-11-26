// The panel's view of capture: the person's switches, and what capture is doing in the tab beside the panel.

import { PLATFORM_ORIGIN, type Platform } from "../capture/address.ts";
import type { TabStatus } from "../messages.ts";
import { DEFAULT_SETTINGS, normalizeSettings, SETTINGS_KEY, type CaptureSettings } from "../settings.ts";

const STATUS_PREFIX = "status:";

export class CaptureClient {
    private currentSettings: CaptureSettings = DEFAULT_SETTINGS;
    private currentStatus: TabStatus | null = null;
    private readonly listeners = new Set<() => void>();

    get settings(): CaptureSettings {
        return this.currentSettings;
    }

    /** What capture is doing in the active tab of this window. */
    get status(): TabStatus | null {
        return this.currentStatus;
    }

    subscribe(listener: () => void): () => void {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    }

    private notify(): void {
        for (const listener of this.listeners) listener();
    }

    /** Reads the current state and starts following it. */
    async start(): Promise<void> {
        chrome.storage.onChanged.addListener((changes, area) => {
            if (area === "local" && SETTINGS_KEY in changes) {
                this.currentSettings = normalizeSettings(changes[SETTINGS_KEY].newValue);
                this.notify();
            } else if (area === "session") {
                void this.refreshStatus();
            }
        });
        chrome.tabs.onActivated.addListener(() => {
            void this.refreshStatus();
        });
        const stored = await chrome.storage.local.get(SETTINGS_KEY);
        this.currentSettings = normalizeSettings(stored[SETTINGS_KEY]);
        await this.refreshStatus();
    }

    private async refreshStatus(): Promise<void> {
        const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
        let status: TabStatus | null = null;
        if (tab?.id !== undefined) {
            const key = `${STATUS_PREFIX}${String(tab.id)}`;
            const stored = await chrome.storage.session.get(key);
            status = (stored[key] as TabStatus | undefined) ?? null;
        }
        this.currentStatus = status;
        this.notify();
    }

    private async save(settings: CaptureSettings): Promise<void> {
        this.currentSettings = settings;
        await chrome.storage.local.set({ [SETTINGS_KEY]: settings });
        this.notify();
    }

    /**
     * Turns a site on or off. Turning it on asks Chrome for access to that one site, so this must run straight from the
     * click. Turning it off gives the access back. Returns false if the person declined.
     */
    async setSite(platform: Platform, on: boolean): Promise<boolean> {
        const origins = [PLATFORM_ORIGIN[platform]];
        if (on && !(await chrome.permissions.request({ origins }))) return false;
        const { sites } = this.currentSettings;
        await this.save({ ...this.currentSettings, sites: { ...sites, [platform]: on } });
        if (!on) await chrome.permissions.remove({ origins }).catch(() => undefined);
        return true;
    }

    async setPaused(paused: boolean): Promise<void> {
        await this.save({ ...this.currentSettings, paused });
    }

    /** Before an erase: capture goes back to off, so nothing can write while the memory is deleted. */
    async resetForErase(): Promise<void> {
        await this.save(DEFAULT_SETTINGS);
        await chrome.storage.session.clear();
        await chrome.permissions.remove({ origins: Object.values(PLATFORM_ORIGIN) }).catch(() => undefined);
    }
}
