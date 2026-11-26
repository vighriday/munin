// Instagram's full-page reels. Its class names are generated and change often, so nothing here uses them: it goes by
// the page's links and landmarks. If those stop adding up, `locate` finds nothing and capture stops with "this site
// changed".

import type { Refusal, ReelRead } from "../messages.ts";
import type { LocatedReel, SiteAdapter } from "./gate.ts";
import { anyVisible, dominantVideo, type PageView } from "./page.ts";
import { hasSponsoredLabel } from "./sponsored.ts";
import { captionText, hashtagsIn, mergeHashtags, tidy, visibleText } from "./text.ts";

const MAIN = 'main, [role="main"]';
// A link to one comment. These exist only where a comment list is on screen.
const COMMENT_LINKS = 'a[href*="/c/"]';
const COMMENT_PATH = /^\/(?:[^/]+\/)?(?:p|reel|reels)\/[^/]+\/c\/\d+/u;
// A link to a conversation. The site's bar links only to the inbox, so these mean a message list is open.
const THREAD_LINKS = 'a[href^="/direct/t/"]';
const AUDIO_LINK = 'a[href^="/reels/audio/"]';
const TAG_LINKS = 'a[href^="/explore/tags/"]';
// Paid placements go out through Meta's link shim or point at its ad pages.
const AD_LINKS = 'a[href*="l.instagram.com"], a[href*="l.facebook.com"], a[href^="/ads/"], a[href*="/about/ads"]';

const USERNAME = /^[A-Za-z0-9._]{1,30}$/u;
const NOT_A_PROFILE: ReadonlySet<string> = new Set([
    "about",
    "accounts",
    "ads",
    "api",
    "challenge",
    "developer",
    "direct",
    "emails",
    "explore",
    "legal",
    "p",
    "privacy",
    "reel",
    "reels",
    "stories",
    "tv",
    "web",
]);

/** The username a link points at, if it's a link to a profile. */
function profileName(link: Element): string | null {
    const href = link.getAttribute("href") ?? "";
    const match = /^\/([^/?#]+)\/(?:reels\/)?(?:[?#].*)?$/u.exec(href);
    const name = match?.[1];
    if (name === undefined || !USERNAME.test(name) || NOT_A_PROFILE.has(name.toLowerCase())) return null;
    return name;
}

function creatorLink(root: Element): Element | null {
    for (const link of root.querySelectorAll("a[href]")) {
        if (profileName(link) !== null) return link;
    }
    return null;
}

// A like or view count beside the video, such as 12.5K, 1,204 or 3 M. It's never a caption.
const COUNT_ONLY = /^[\p{N}.,\s]+\p{L}{0,3}$/u;

/** The element that holds the caption: the longest text in the reel that isn't a link, a control, a time or a count. */
function captionElement(container: Element): Element | null {
    const candidates = [...container.querySelectorAll('h1, [dir="auto"]')].filter(
        (element) =>
            element.closest('a, button, time, [role="button"], [role="menu"], [role="listbox"]') === null &&
            element.parentElement?.closest('h1, [dir="auto"]') == null,
    );
    let best: Element | null = null;
    let bestLength = 0;
    for (const candidate of candidates) {
        const text = captionText(candidate);
        if (COUNT_ONLY.test(text)) continue;
        const { length } = text;
        if (length > bestLength) {
            best = candidate;
            bestLength = length;
        }
    }
    return best;
}

export const instagramAdapter: SiteAdapter = {
    platform: "instagram",

    refusal(page: PageView): Refusal | null {
        if (anyVisible(page, THREAD_LINKS)) return "messages";
        for (const link of page.document.querySelectorAll(COMMENT_LINKS)) {
            if (COMMENT_PATH.test(link.getAttribute("href") ?? "") && page.isVisible(link)) return "comments";
        }
        return null;
    },

    locate(page: PageView): LocatedReel | null {
        const main = page.document.querySelector(MAIN);
        if (main === null) return null;
        // Signal one: the window is filled by a video in the main landmark.
        const video = dominantVideo(page, main.querySelectorAll("video"));
        if (video === null) return null;
        // Signal two: right around that video, and around no other, is a link to its creator. The landmark itself is too
        // wide to count as "around" it.
        for (let node = video.parentElement; node !== null && node !== main; node = node.parentElement) {
            if (node.querySelectorAll("video").length > 1) return null;
            if (creatorLink(node) !== null) return { video, container: node };
        }
        return null;
    },

    isAd(reel: LocatedReel): boolean {
        if (reel.container.querySelector(AD_LINKS) !== null) return true;
        return hasSponsoredLabel(reel.container, captionElement(reel.container));
    },

    read(reel: LocatedReel): ReelRead {
        const { container } = reel;
        const link = creatorLink(container);
        const element = captionElement(container);
        const caption = element === null ? "" : captionText(element);
        const linked = [...container.querySelectorAll(TAG_LINKS)].map((tag) => tidy(visibleText(tag).text));
        const audio = container.querySelector(AUDIO_LINK);
        return {
            creator: link === null ? "" : (profileName(link) ?? ""),
            caption,
            hashtags: mergeHashtags(hashtagsIn(caption), linked.flatMap(hashtagsIn)),
            music: audio === null ? "" : tidy(visibleText(audio).text),
        };
    },
};
