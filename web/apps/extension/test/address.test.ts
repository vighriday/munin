import { describe, expect, test } from "vitest";
import { parseReelUrl } from "../src/capture/address.ts";

describe("the allowlist", () => {
    test.each([
        ["https://www.youtube.com/shorts/abcDEF12345", "youtube", "abcDEF12345", "yt:abcDEF12345"],
        ["https://www.youtube.com/shorts/abc-DEF_123/", "youtube", "abc-DEF_123", "yt:abc-DEF_123"],
        ["https://www.youtube.com/shorts/abcDEF12345?feature=share", "youtube", "abcDEF12345", "yt:abcDEF12345"],
        ["https://www.instagram.com/reels/CxYzAbC12_d/", "instagram", "CxYzAbC12_d", "ig:CxYzAbC12_d"],
        ["https://www.instagram.com/reel/CxYzAbC12_d/", "instagram", "CxYzAbC12_d", "ig:CxYzAbC12_d"],
        ["https://www.instagram.com/reel/CxYzAbC12_d", "instagram", "CxYzAbC12_d", "ig:CxYzAbC12_d"],
        ["https://www.instagram.com/reels/CxYzAbC12_d/?hl=hi#x", "instagram", "CxYzAbC12_d", "ig:CxYzAbC12_d"],
    ])("allows %s", (href, platform, videoId, reelId) => {
        expect(parseReelUrl(href)).toEqual({ platform, videoId, reelId });
    });

    test.each([
        // Instagram: everything that isn't a full-page reel.
        "https://www.instagram.com/",
        "https://www.instagram.com/direct/inbox/",
        "https://www.instagram.com/direct/t/1234567890/",
        "https://www.instagram.com/stories/someone/1234567890/",
        "https://www.instagram.com/explore/",
        "https://www.instagram.com/explore/search/",
        "https://www.instagram.com/explore/tags/pasta/",
        "https://www.instagram.com/someone/",
        "https://www.instagram.com/someone/reels/",
        "https://www.instagram.com/someone/reel/CxYzAbC12_d/",
        "https://www.instagram.com/p/CxYzAbC12_d/",
        "https://www.instagram.com/reels/",
        "https://www.instagram.com/reel/",
        "https://www.instagram.com/reels/audio/",
        "https://www.instagram.com/reels/audio/1234567890/",
        "https://www.instagram.com/reel/CxYzAbC12_d/comments/",
        "https://www.instagram.com/reel/CxYzAbC12_d/c/123456/",
        // YouTube: everything that isn't a Short.
        "https://www.youtube.com/",
        "https://www.youtube.com/watch?v=abcDEF12345",
        "https://www.youtube.com/shorts/",
        "https://www.youtube.com/shorts/abcDEF12345/extra",
        "https://www.youtube.com/feed/subscriptions",
        "https://www.youtube.com/results?search_query=shorts",
        "https://www.youtube.com/@someone/shorts",
        "https://www.youtube.com/playlist?list=PL123",
        // Other hosts and forms.
        "https://m.youtube.com/shorts/abcDEF12345",
        "https://music.youtube.com/shorts/abcDEF12345",
        "https://youtube.com/shorts/abcDEF12345",
        "https://instagram.com/reels/CxYzAbC12_d/",
        "https://m.instagram.com/reels/CxYzAbC12_d/",
        "https://www.youtube.com.example.com/shorts/abcDEF12345",
        "https://example.com/www.youtube.com/shorts/abcDEF12345",
        "http://www.youtube.com/shorts/abcDEF12345",
        "https://www.youtube.com:8443/shorts/abcDEF12345",
        "https://user:pass@www.youtube.com/shorts/abcDEF12345",
        "chrome://settings/",
        "not a url",
        "",
    ])("refuses %s", (href) => {
        expect(parseReelUrl(href)).toBeNull();
    });

    test("one video is one memory, whichever of Instagram's two addresses it's on", () => {
        const reels = parseReelUrl("https://www.instagram.com/reels/CxYzAbC12_d/");
        const reel = parseReelUrl("https://www.instagram.com/reel/CxYzAbC12_d/");
        expect(reels?.reelId).toBe(reel?.reelId);
    });
});
