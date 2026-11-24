// The service worker's decisions, with the browser behind `ControllerPorts`. It injects the capture script only on
// allowlisted pages, never in a private window, and writes reports only while the person has capture on.

import type { Reel } from "@munin/memory";
import { parseReelUrl, PLATFORM_HOST, type Platform } from "../capture/address.ts";
import { parseContentMessage, type TabStatus, type WatchReport } from "../messages.ts";
import { mayCapture, type CaptureSettings } from "../settings.ts";
import { applyReport } from "./ingest.ts";

export interface OpenTab {
    readonly id: number;
    readonly url: string;
    readonly incognito: boolean;
}

/** Who sent a message, as the browser reports it. */
export interface MessageSender {
    readonly extensionId: string | undefined;
    readonly tabId: number | undefined;
    readonly frameId: number | undefined;
    readonly incognito: boolean | undefined;
    readonly url: string | undefined;
}

export interface ControllerPorts {
    readonly extensionId: string;
    settings(): Promise<CaptureSettings>;
    /** Open tabs on an allowlisted page. */
    reelTabs(): Promise<readonly OpenTab[]>;
    /** Tabs with a status on record, and the status. */
    statuses(): Promise<readonly { readonly tabId: number; readonly status: TabStatus }[]>;
    inject(tabId: number): Promise<void>;
    setBadge(tabId: number, text: string): Promise<void>;
    setStatus(tabId: number, status: TabStatus | null): Promise<void>;
    lastReel(tabId: number): Promise<string | null>;
    rememberReel(tabId: number, reelId: string | null): Promise<void>;
    updateReel(id: string, change: (latest: Reel | null) => Reel | null): Promise<Reel | null>;
    /** Opens the store again, after an erase in the panel closed the connection. */
    reopenStore(): Promise<void>;
    /** Tells any open panel that a reel changed. */
    announce(reelId: string): void;
}

/** What the toolbar badge says for a status. */
export function badgeFor(status: TabStatus | null): string {
    switch (status?.state) {
        case "watching":
        case "waiting":
            return "REC";
        case "changed":
            return "!";
        default:
            return "";
    }
}

function hostOf(url: string | undefined): string | null {
    if (url === undefined) return null;
    try {
        return new URL(url).hostname;
    } catch {
        return null;
    }
}

function platformOfReel(reelId: string): Platform {
    return reelId.startsWith("yt:") ? "youtube" : "instagram";
}

export class CaptureController {
    private readonly ports: ControllerPorts;
    // Messages from a tab are handled in the order they arrived.
    private queue: Promise<unknown> = Promise.resolve();

    constructor(ports: ControllerPorts) {
        this.ports = ports;
    }

    /** A tab's address changed, including a change the site made without loading a page. */
    async tabChanged(tab: OpenTab): Promise<void> {
        if (tab.incognito) return;
        const address = parseReelUrl(tab.url);
        if (address === null) {
            await this.clear(tab.id);
            return;
        }
        const settings = await this.ports.settings();
        if (mayCapture(settings, address.platform)) await this.ports.inject(tab.id).catch(() => undefined);
        else await this.clear(tab.id);
    }

    async tabClosed(tabId: number): Promise<void> {
        await this.ports.setStatus(tabId, null).catch(() => undefined);
        await this.ports.rememberReel(tabId, null).catch(() => undefined);
    }

    /** The person changed a switch: start where it's now allowed, and clear the badge where it isn't. */
    async settingsChanged(): Promise<void> {
        const settings = await this.ports.settings();
        for (const { tabId, status } of await this.ports.statuses()) {
            if (status.platform === null || !mayCapture(settings, status.platform)) await this.clear(tabId);
        }
        for (const tab of await this.ports.reelTabs()) await this.tabChanged(tab);
    }

    /** A message from a capture script. Rejects if a report could not be stored, so that it's sent again. */
    receive(raw: unknown, sender: MessageSender): Promise<void> {
        const run = this.queue.then(() => this.handle(raw, sender));
        this.queue = run.catch(() => undefined);
        return run;
    }

    private async handle(raw: unknown, sender: MessageSender): Promise<void> {
        const { tabId } = sender;
        if (sender.extensionId !== this.ports.extensionId) return;
        if (tabId === undefined || sender.incognito !== false || sender.frameId !== 0) return;
        const message = parseContentMessage(raw);
        if (message === null) return;
        const host = hostOf(sender.url);
        switch (message.type) {
            case "munin/status":
                await this.showStatus(tabId, message.status, host);
                return;
            case "munin/report":
                if (PLATFORM_HOST[message.report.platform] === host) await this.store(tabId, message.report);
                return;
            case "munin/withdraw": {
                if (PLATFORM_HOST[platformOfReel(message.reelId)] !== host) return;
                await this.write(message.reelId, () => null);
                this.ports.announce(message.reelId);
                return;
            }
        }
    }

    private async showStatus(tabId: number, status: TabStatus, host: string | null): Promise<void> {
        if (status.platform === null) {
            await this.clear(tabId);
            return;
        }
        if (PLATFORM_HOST[status.platform] !== host) return;
        if (!mayCapture(await this.ports.settings(), status.platform)) {
            await this.clear(tabId);
            return;
        }
        await this.ports.setStatus(tabId, status).catch(() => undefined);
        await this.ports.setBadge(tabId, badgeFor(status)).catch(() => undefined);
    }

    private async store(tabId: number, report: WatchReport): Promise<void> {
        if (!mayCapture(await this.ports.settings(), report.platform)) return;
        const continuing = (await this.ports.lastReel(tabId)) === report.reelId;
        await this.write(report.reelId, (latest) => applyReport(latest, report, continuing), report.platform);
        await this.ports.rememberReel(tabId, report.reelId);
        this.ports.announce(report.reelId);
    }

    private async write(
        reelId: string,
        change: (latest: Reel | null) => Reel | null,
        platform: Platform = platformOfReel(reelId),
    ): Promise<void> {
        try {
            await this.ports.updateReel(reelId, change);
        } catch {
            // An erase in the panel closes this connection. If capture is still on, it's the next memory's first write.
            if (!mayCapture(await this.ports.settings(), platform)) return;
            await this.ports.reopenStore();
            await this.ports.updateReel(reelId, change);
        }
    }

    private async clear(tabId: number): Promise<void> {
        await this.ports.setStatus(tabId, null).catch(() => undefined);
        await this.ports.setBadge(tabId, "").catch(() => undefined);
    }
}
