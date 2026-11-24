// The allowlist: the only place that says which pages may be captured. Whatever it doesn't match is left alone, and that
// includes Instagram's messages, stories, feed, search and profiles, and YouTube's regular watch pages.

export type Platform = "youtube" | "instagram";

export const PLATFORMS: readonly Platform[] = ["youtube", "instagram"];

/** A short video's place on its site. */
export interface ReelAddress {
    readonly platform: Platform;
    readonly videoId: string;
    /** The memory's id: one video is one memory, however many times it's watched. */
    readonly reelId: string;
}

const HOSTS: ReadonlyMap<string, Platform> = new Map([
    ["www.youtube.com", "youtube"],
    ["www.instagram.com", "instagram"],
]);

/** The host each platform runs on. */
export const PLATFORM_HOST: Readonly<Record<Platform, string>> = {
    youtube: "www.youtube.com",
    instagram: "www.instagram.com",
};

/** The host permission a platform's switch asks for. */
export const PLATFORM_ORIGIN: Readonly<Record<Platform, string>> = {
    youtube: "https://www.youtube.com/*",
    instagram: "https://www.instagram.com/*",
};

/** Match patterns for the pages capture may run on. */
export const REEL_URL_PATTERNS: readonly string[] = [
    "https://www.youtube.com/shorts/*",
    "https://www.instagram.com/reels/*",
    "https://www.instagram.com/reel/*",
];

const YOUTUBE_SHORT = /^\/shorts\/([A-Za-z0-9_-]{6,32})\/?$/u;
// Eight characters at least: the shortest real shortcode is longer, and `/reels/audio/` and its like are shorter.
const INSTAGRAM_REEL = /^\/reels?\/([A-Za-z0-9_-]{8,64})\/?$/u;

const ID_PREFIX: Readonly<Record<Platform, string>> = { youtube: "yt", instagram: "ig" };

/** Reads a URL against the allowlist. Anything that isn't exactly a Short or a full-page reel is `null`. */
export function parseReelUrl(href: string): ReelAddress | null {
    let url: URL;
    try {
        url = new URL(href);
    } catch {
        return null;
    }
    if (url.protocol !== "https:" || url.username !== "" || url.password !== "" || url.port !== "") return null;
    const platform = HOSTS.get(url.hostname);
    if (platform === undefined) return null;
    const match = (platform === "youtube" ? YOUTUBE_SHORT : INSTAGRAM_REEL).exec(url.pathname);
    const videoId = match?.[1];
    if (videoId === undefined) return null;
    return { platform, videoId, reelId: `${ID_PREFIX[platform]}:${videoId}` };
}
