// The capture script. The service worker injects it only on an allowlisted page, and it stops itself the moment the page
// leaves the allowlist or the person turns capture off. It only ever reads: it doesn't touch the page.

import { mayCapture, normalizeSettings, SETTINGS_KEY } from "../settings.ts";
import type { ContentMessage } from "../messages.ts";
import { parseReelUrl } from "./address.ts";
import { livePage } from "./page.ts";
import { CaptureRunner } from "./runner.ts";

const TICK_MS = 1000;
const RUNNING = Symbol.for("munin.capture.running");

async function send(message: ContentMessage): Promise<void> {
    const reply = await chrome.runtime.sendMessage<ContentMessage, { ok?: unknown } | undefined>(message);
    if (reply?.ok !== true) throw new Error("not accepted");
}

function contextAlive(): boolean {
    return (chrome.runtime as { id?: string } | undefined)?.id !== undefined;
}

async function start(): Promise<void> {
    const scope = globalThis as unknown as Record<symbol, boolean | undefined>;
    if (scope[RUNNING] === true) return;
    const address = parseReelUrl(location.href);
    if (address === null) return;
    scope[RUNNING] = true;
    const stored = await chrome.storage.local.get(SETTINGS_KEY);
    if (!mayCapture(normalizeSettings(stored[SETTINGS_KEY]), address.platform)) {
        scope[RUNNING] = false;
        return;
    }

    const runner = new CaptureRunner({ page: livePage(window), href: () => location.href, now: Date.now, send });

    const onVisibility = (): void => {
        if (document.visibilityState === "hidden") runner.flush();
    };
    const onPageHide = (): void => {
        runner.stop();
    };
    const onSettings = (changes: Record<string, chrome.storage.StorageChange>, area: string): void => {
        if (area !== "local" || !(SETTINGS_KEY in changes)) return;
        if (mayCapture(normalizeSettings(changes[SETTINGS_KEY].newValue), address.platform)) return;
        runner.stop();
        shutDown();
    };
    const timer = setInterval(() => {
        if (!contextAlive()) {
            shutDown();
            return;
        }
        if (!runner.tick()) shutDown();
    }, TICK_MS);

    function shutDown(): void {
        clearInterval(timer);
        document.removeEventListener("visibilitychange", onVisibility);
        window.removeEventListener("pagehide", onPageHide);
        if (contextAlive()) chrome.storage.onChanged.removeListener(onSettings);
        scope[RUNNING] = false;
    }

    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener("pagehide", onPageHide);
    chrome.storage.onChanged.addListener(onSettings);
    if (!runner.tick()) shutDown();
}

void start();
