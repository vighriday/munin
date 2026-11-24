// One tab's capture loop, apart from the browser's timers so it can be driven by a test. Each tick reads the address
// first: the moment the page leaves the allowlist, nothing more is read from it.

import type { ContentMessage, ReelRead, TabStatus } from "../messages.ts";
import { MAX_CAPTION, MAX_CREATOR, MAX_HASHTAGS, MAX_MUSIC } from "../messages.ts";
import { parseReelUrl, type Platform } from "./address.ts";
import type { PlayerSample } from "./clock.ts";
import { assess, menuOpen, type SiteAdapter, type Verdict } from "./gate.ts";
import { instagramAdapter } from "./instagram.ts";
import type { PageView } from "./page.ts";
import { CaptureTracker, type TrackerStep } from "./tracker.ts";
import { youtubeAdapter } from "./youtube.ts";

export const ADAPTERS: Readonly<Record<Platform, SiteAdapter>> = {
    youtube: youtubeAdapter,
    instagram: instagramAdapter,
};

export interface RunnerPorts {
    readonly page: PageView;
    href(): string;
    now(): number;
    /** Delivers a message, rejecting if it wasn't accepted. */
    send(message: ContentMessage): Promise<void>;
}

const MAX_HASHTAG = 120;
const MAX_QUEUED = 40;
// A tab's badge is cleared when the tab navigates, so the status is repeated this often even if it hasn't changed.
const STATUS_REPEAT_MS = 10_000;

/** Cuts text to a length without splitting a surrogate pair. */
export function clip(text: string, max: number): string {
    if (text.length <= max) return text;
    const unit = text.charCodeAt(max - 1);
    return text.slice(0, unit >= 0xd800 && unit <= 0xdbff ? max - 1 : max);
}

function clipRead(read: ReelRead): ReelRead {
    return {
        creator: clip(read.creator, MAX_CREATOR),
        caption: clip(read.caption, MAX_CAPTION),
        hashtags: read.hashtags.filter((tag) => tag.length <= MAX_HASHTAG).slice(0, MAX_HASHTAGS),
        music: clip(read.music, MAX_MUSIC),
    };
}

function sampleOf(video: HTMLVideoElement, doc: Document, at: number): PlayerSample {
    return {
        at,
        tabVisible: doc.visibilityState === "visible",
        paused: video.paused,
        ended: video.ended,
        readyState: video.readyState,
        position: video.currentTime,
        duration: Number.isFinite(video.duration) ? video.duration : 0,
        source: video.currentSrc,
    };
}

export class CaptureRunner {
    private readonly ports: RunnerPorts;
    private readonly tracker = new CaptureTracker();
    private readonly queue: ContentMessage[] = [];
    private sending = false;
    private lastStatus = "";
    private lastStatusAt = 0;

    constructor(ports: RunnerPorts) {
        this.ports = ports;
    }

    /** One look at the page. Returns false once it has left the allowlist, and the loop should stop. */
    tick(): boolean {
        const at = this.ports.now();
        const address = parseReelUrl(this.ports.href());
        if (address === null) {
            this.stop();
            return false;
        }
        const adapter = ADAPTERS[address.platform];
        const { page } = this.ports;
        let verdict: Verdict;
        let sample: PlayerSample | null = null;
        let read: ReelRead | null = null;
        try {
            // A tab that isn't on screen is left completely alone.
            verdict = page.document.visibilityState === "visible" ? assess(adapter, page) : { kind: "hidden" };
            if (verdict.kind === "player") {
                sample = sampleOf(verdict.reel.video, page.document, at);
                if (!menuOpen(page)) read = clipRead(adapter.read(verdict.reel, page));
            }
        } catch {
            // A page that can't be understood is not read.
            verdict = { kind: "unknown" };
            sample = null;
            read = null;
        }
        this.apply(this.tracker.observe({ at, address, verdict, sample, read }), at);
        return true;
    }

    /** Reports the watch time so far: the tab was hidden or the page is going away. */
    flush(): void {
        for (const report of this.tracker.flush(this.ports.now())) this.enqueue({ type: "munin/report", report });
        void this.drain();
    }

    /** Ends the current viewing and says the tab is idle. */
    stop(): void {
        const at = this.ports.now();
        for (const report of this.tracker.finish(at)) this.enqueue({ type: "munin/report", report });
        void this.drain();
        this.sendStatus({ state: "idle", platform: null, refusal: null, reelId: null }, at);
    }

    private apply(step: TrackerStep, at: number): void {
        for (const report of step.reports) this.enqueue({ type: "munin/report", report });
        for (const reelId of step.withdrawn) this.enqueue({ type: "munin/withdraw", reelId });
        void this.drain();
        this.sendStatus(step.status, at);
    }

    private enqueue(message: ContentMessage): void {
        this.queue.push(message);
        if (this.queue.length > MAX_QUEUED) this.queue.shift();
    }

    /** Sends what's queued, in order. What couldn't be delivered stays queued for the next tick. */
    private async drain(): Promise<void> {
        if (this.sending) return;
        this.sending = true;
        try {
            for (let next = this.queue[0]; next !== undefined; next = this.queue[0]) {
                await this.ports.send(next);
                this.queue.shift();
            }
        } catch {
            // The service worker may be restarting. The next tick tries again.
        } finally {
            this.sending = false;
        }
    }

    private sendStatus(status: TabStatus, at: number): void {
        const key = JSON.stringify(status);
        if (key === this.lastStatus && at - this.lastStatusAt < STATUS_REPEAT_MS) return;
        this.lastStatus = key;
        this.lastStatusAt = at;
        this.ports.send({ type: "munin/status", status }).catch(() => undefined);
    }
}
