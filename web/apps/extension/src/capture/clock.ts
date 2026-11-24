// True watch time. It advances only between two moments when the tab was visible and the video was really moving, so a
// pause, a hidden tab, a stall or a sleeping laptop adds nothing.

/** One look at the player. */
export interface PlayerSample {
    readonly at: number;
    readonly tabVisible: boolean;
    readonly paused: boolean;
    readonly ended: boolean;
    readonly readyState: number;
    readonly position: number;
    readonly duration: number;
    readonly source: string;
}

export interface WatchClock {
    readonly seconds: number;
    readonly replays: number;
    /** The last moment the player was running, to count from. */
    readonly previous: PlayerSample | null;
    /** Whether the player is running now. */
    readonly running: boolean;
}

export const NEW_CLOCK: WatchClock = Object.freeze({ seconds: 0, replays: 0, previous: null, running: false });

// A tick can't add more than this, so a throttled timer or a laptop waking up can't inflate the total.
const MAX_TICK_SECONDS = 2;
// HTMLMediaElement.HAVE_FUTURE_DATA: there's enough to keep playing.
const CAN_PLAY = 3;
const END_WINDOW_SECONDS = 1.5;
const END_WINDOW_SHARE = 0.15;

function isRunning(sample: PlayerSample): boolean {
    return sample.tabVisible && !sample.paused && !sample.ended && sample.readyState >= CAN_PLAY;
}

/** Whether playback went from the end of the video back to its start, which is what a replay looks like. */
export function looped(before: number, after: number, duration: number): boolean {
    if (!Number.isFinite(duration) || duration <= 0) return false;
    const window = Math.max(END_WINDOW_SECONDS, duration * END_WINDOW_SHARE);
    return before >= duration - window && after <= window && before - after >= Math.min(1, duration / 2);
}

/** The clock after one more look at the player. */
export function tickClock(clock: WatchClock, sample: PlayerSample): WatchClock {
    if (!isRunning(sample)) return { ...clock, previous: null, running: false };
    const { previous } = clock;
    if (previous === null) return { ...clock, previous: sample, running: true };
    const replay = looped(previous.position, sample.position, sample.duration);
    if (!replay && sample.position <= previous.position) {
        // Stalled, or the person moved it back: nothing was watched in this step.
        return { ...clock, previous: sample, running: sample.position < previous.position };
    }
    const elapsed = Math.max(0, (sample.at - previous.at) / 1000);
    return {
        seconds: clock.seconds + Math.min(elapsed, MAX_TICK_SECONDS),
        replays: clock.replays + (replay ? 1 : 0),
        previous: sample,
        running: true,
    };
}

/** Stops counting until the player is seen running again. */
export function holdClock(clock: WatchClock): WatchClock {
    return { ...clock, previous: null, running: false };
}
