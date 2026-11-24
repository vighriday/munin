// One tab's capture, as a pure state machine: it takes what the page looked like at each tick and says what to report.
// The video id is the boundary of a reel, and nothing leaves until the reel has really been watched.

import type { CaptureState, ReelRead, Refusal, TabStatus, WatchReport } from "../messages.ts";
import type { ReelAddress } from "./address.ts";
import { holdClock, NEW_CLOCK, tickClock, type PlayerSample, type WatchClock } from "./clock.ts";
import type { Verdict } from "./gate.ts";
import { mergeHashtags } from "./text.ts";

/** A reel scrolled past in less than this leaves no memory. */
export const MIN_WATCH_SECONDS = 3;
/** How much watch time may build up before it's reported, so a crash loses little. */
export const REPORT_EVERY_SECONDS = 15;
/** How long a page may look unknown before capture says the site changed, since a loading page looks unknown too. */
export const UNKNOWN_GRACE_MS = 8000;
// After a reel changes, the page may still show the old one's words and video for a moment.
const SETTLE_MS = 1500;
const STALE_READ_MS = 5000;

export interface Observation {
    readonly at: number;
    readonly address: ReelAddress | null;
    readonly verdict: Verdict | null;
    readonly sample: PlayerSample | null;
    readonly read: ReelRead | null;
}

export interface TrackerStep {
    readonly status: TabStatus;
    readonly reports: readonly WatchReport[];
    readonly withdrawn: readonly string[];
}

interface Viewing {
    readonly address: ReelAddress;
    readonly startedAt: number;
    clock: WatchClock;
    source: string | null;
    read: ReelRead | null;
    readChanged: boolean;
    isAd: boolean;
    reported: boolean;
    reportedSeconds: number;
    reportedReplays: number;
    durationSeconds: number;
}

function mergeRead(existing: ReelRead | null, incoming: ReelRead): ReelRead {
    if (existing === null) return incoming;
    return {
        creator: existing.creator !== "" ? existing.creator : incoming.creator,
        // An expanded caption is longer, and a shorter one never replaces what was already read.
        caption: incoming.caption.length > existing.caption.length ? incoming.caption : existing.caption,
        hashtags: mergeHashtags(existing.hashtags, incoming.hashtags),
        music: existing.music !== "" ? existing.music : incoming.music,
    };
}

function sameRead(a: ReelRead, b: ReelRead): boolean {
    return (
        a.creator === b.creator &&
        a.caption === b.caption &&
        a.music === b.music &&
        a.hashtags.length === b.hashtags.length
    );
}

export class CaptureTracker {
    private viewing: Viewing | null = null;
    private previousRead: ReelRead | null = null;
    private unknownSince: number | null = null;

    /** Takes one look at the page. */
    observe(observation: Observation): TrackerStep {
        const { at, address, verdict } = observation;
        const reports: WatchReport[] = [];
        const withdrawn: string[] = [];
        if (this.viewing !== null && this.viewing.address.reelId !== address?.reelId) {
            this.endViewing(at, reports);
        }
        if (address === null || verdict === null) {
            this.unknownSince = null;
            return { status: idleStatus(), reports, withdrawn };
        }
        const viewing = (this.viewing ??= startViewing(address, at));
        const status = (state: CaptureState, refusal: Refusal | null = null): TrackerStep => ({
            status: { state, platform: address.platform, refusal, reelId: address.reelId },
            reports,
            withdrawn,
        });

        if (verdict.kind !== "unknown") this.unknownSince = null;
        switch (verdict.kind) {
            case "ad":
                // Taken back even if nothing was reported in this viewing: an earlier one may have stored it.
                if (!viewing.isAd) withdrawn.push(address.reelId);
                viewing.isAd = true;
                viewing.reported = false;
                viewing.read = null;
                viewing.clock = holdClock(viewing.clock);
                return status("ad");
            case "refused":
                viewing.clock = holdClock(viewing.clock);
                return status("held", verdict.refusal);
            case "unknown":
                viewing.clock = holdClock(viewing.clock);
                this.unknownSince ??= at;
                return status(at - this.unknownSince >= UNKNOWN_GRACE_MS ? "changed" : "waiting");
            case "hidden":
                viewing.clock = holdClock(viewing.clock);
                return status(viewing.isAd ? "ad" : "waiting");
            case "player":
                break;
        }
        if (viewing.isAd) return status("ad");

        const { sample } = observation;
        if (sample === null) {
            viewing.clock = holdClock(viewing.clock);
            return status("waiting");
        }
        if (!this.followSource(viewing, sample, at)) {
            viewing.clock = holdClock(viewing.clock);
            return status("held", "item-changed");
        }
        viewing.clock = tickClock(viewing.clock, sample);
        if (Number.isFinite(sample.duration) && sample.duration > 0) viewing.durationSeconds = sample.duration;
        if (observation.read !== null) this.noteRead(viewing, observation.read, at);
        this.report(viewing, at, reports, false);
        return status(viewing.clock.running ? "watching" : "waiting");
    }

    /** Reports what hasn't been reported yet: the tab was hidden, or the page is going away. */
    flush(at: number): readonly WatchReport[] {
        const reports: WatchReport[] = [];
        if (this.viewing !== null) this.report(this.viewing, at, reports, true);
        return reports;
    }

    /** Ends the current viewing and reports what's left of it. */
    finish(at: number): readonly WatchReport[] {
        const reports: WatchReport[] = [];
        if (this.viewing !== null) this.endViewing(at, reports);
        return reports;
    }

    /**
     * Whether the player is still on the video this viewing began with. If it moves to another while the address stays,
     * it isn't this reel any more (an ad between reels does this), so the time and words can't be credited to it.
     */
    private followSource(viewing: Viewing, sample: PlayerSample, at: number): boolean {
        if (sample.source === "") return viewing.source === null;
        if (viewing.source === null) {
            viewing.source = sample.source;
            return true;
        }
        if (sample.source === viewing.source) return true;
        if (at - viewing.startedAt <= SETTLE_MS) {
            // A shared player was still on the previous video when this one began.
            viewing.source = sample.source;
            viewing.clock = NEW_CLOCK;
            return true;
        }
        return false;
    }

    private noteRead(viewing: Viewing, read: ReelRead, at: number): void {
        if (read.creator === "" && read.caption === "") return;
        const age = at - viewing.startedAt;
        if (age < SETTLE_MS) return;
        const previous = this.previousRead;
        if (age < STALE_READ_MS && previous !== null && sameRead(read, previous)) return;
        const merged = mergeRead(viewing.read, read);
        if (viewing.read === null || !sameRead(merged, viewing.read)) {
            viewing.read = merged;
            viewing.readChanged = true;
        }
    }

    private report(viewing: Viewing, at: number, reports: WatchReport[], force: boolean): void {
        if (viewing.isAd || viewing.read === null || viewing.clock.seconds < MIN_WATCH_SECONDS) return;
        const seconds = viewing.clock.seconds - viewing.reportedSeconds;
        const replays = viewing.clock.replays - viewing.reportedReplays;
        const due = force
            ? !viewing.reported || seconds > 0 || replays > 0 || viewing.readChanged
            : !viewing.reported || seconds >= REPORT_EVERY_SECONDS;
        if (!due) return;
        reports.push({
            reelId: viewing.address.reelId,
            platform: viewing.address.platform,
            seconds,
            replays,
            durationSeconds: viewing.durationSeconds,
            newViewing: !viewing.reported,
            read: viewing.read,
            at,
        });
        viewing.reported = true;
        viewing.reportedSeconds = viewing.clock.seconds;
        viewing.reportedReplays = viewing.clock.replays;
        viewing.readChanged = false;
    }

    private endViewing(at: number, reports: WatchReport[]): void {
        const viewing = this.viewing;
        if (viewing === null) return;
        this.report(viewing, at, reports, true);
        if (viewing.read !== null) this.previousRead = viewing.read;
        this.viewing = null;
        this.unknownSince = null;
    }
}

function startViewing(address: ReelAddress, at: number): Viewing {
    return {
        address,
        startedAt: at,
        clock: NEW_CLOCK,
        source: null,
        read: null,
        readChanged: false,
        isAd: false,
        reported: false,
        reportedSeconds: 0,
        reportedReplays: 0,
        durationSeconds: 0,
    };
}

function idleStatus(): TabStatus {
    return { state: "idle", platform: null, refusal: null, reelId: null };
}
