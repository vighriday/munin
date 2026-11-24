// YouTube Shorts. These selectors come from the desktop site's custom elements, which is what makes them independent of
// the interface language. When YouTube renames them, `locate` finds nothing and capture stops with "this site changed".

import type { Refusal, ReelRead } from "../messages.ts";
import type { LocatedReel, SiteAdapter } from "./gate.ts";
import { anyVisible, dominantVideo, type PageView } from "./page.ts";
import { captionText, hashtagsIn, mergeHashtags, tidy, visibleText } from "./text.ts";

const EXPANDED = '[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"]';
const COMMENTS =
    `ytd-engagement-panel-section-list-renderer[target-id*="comments"]${EXPANDED}, ` +
    "ytd-comments, ytd-comment-thread-renderer, ytd-comment-view-model, ytd-comment-simplebox-renderer";
const DESCRIPTION_PANEL = `ytd-engagement-panel-section-list-renderer[target-id*="description"]${EXPANDED}`;
const DESCRIPTION_BODY =
    "ytd-expandable-video-description-body-renderer yt-attributed-string, " +
    "ytd-text-inline-expander yt-attributed-string, #description yt-attributed-string, #description";

const SHORTS_PAGE = "ytd-shorts";
const ACTIVE_REEL = "ytd-reel-video-renderer[is-active]";
const SHARED_PLAYER = "#shorts-player video";

// The reel's own furniture: its action rail or metadata panel. A plain video on the page has neither.
const REEL_FURNITURE =
    "ytd-reel-player-overlay-renderer, reel-action-bar-view-model, yt-reel-metapanel-view-model, " +
    "ytd-reel-player-header-renderer, #actions";

const AD_MARKS =
    "ytd-ad-slot-renderer, ytd-in-feed-ad-layout-renderer, ytd-promoted-sparkles-web-renderer, " +
    'ytd-display-ad-renderer, .ad-showing, .ad-interrupting, .ytp-ad-player-overlay, [class*="badge-shape--ad"]';
const PLAYER_IN_AD = "#shorts-player.ad-showing, #shorts-player.ad-interrupting";
const PAID_PROMOTION = ".ytp-paid-content-overlay";

const TITLE =
    "yt-shorts-video-title-view-model h2, h2.ytShortsVideoTitleViewModelShortsVideoTitle, " +
    "ytd-reel-player-header-renderer h2, h2.title";
const CHANNEL =
    "yt-reel-channel-bar-view-model a, ytd-reel-player-header-renderer ytd-channel-name a, " +
    "#channel-name a, ytd-channel-name a";
const MUSIC = 'reel-sound-metadata-view-model, [class*="ReelSoundMetadata"], a[href^="/source/"]';
const TAG_LINKS = 'a[href^="/hashtag/"]';

function handleFrom(link: Element): string {
    const shown = tidy(visibleText(link).text);
    if (shown !== "") return shown;
    const path = link.getAttribute("href") ?? "";
    const handle = /^\/(@[^/?#]+)/u.exec(path)?.[1];
    if (handle === undefined) return "";
    try {
        return decodeURIComponent(handle);
    } catch {
        return handle;
    }
}

function creatorOf(container: Element): string {
    for (const link of container.querySelectorAll(CHANNEL)) {
        const name = handleFrom(link);
        if (name !== "") return name;
    }
    // A mention inside the title is a link of the same shape, so the title is ruled out.
    for (const link of container.querySelectorAll('a[href^="/@"], a[href^="/channel/"]')) {
        if (link.closest(TITLE) === null) {
            const name = handleFrom(link);
            if (name !== "") return name;
        }
    }
    return "";
}

export const youtubeAdapter: SiteAdapter = {
    platform: "youtube",

    refusal(page: PageView): Refusal | null {
        return anyVisible(page, COMMENTS) ? "comments" : null;
    },

    locate(page: PageView): LocatedReel | null {
        const shorts = page.document.querySelector(SHORTS_PAGE);
        if (shorts === null || !page.isVisible(shorts)) return null;
        const active = shorts.querySelector(ACTIVE_REEL);
        if (active === null) return null;
        // Signal one: the window is filled by a video. Depending on the build it sits in the reel or in a shared player.
        const inReel = [...active.querySelectorAll("video")];
        const candidates = inReel.length > 0 ? inReel : [...shorts.querySelectorAll<HTMLVideoElement>(SHARED_PLAYER)];
        const video = dominantVideo(page, candidates);
        if (video === null) return null;
        // Signal two: the active reel carries a reel's furniture.
        if (active.querySelector(REEL_FURNITURE) === null) return null;
        return { video, container: active };
    },

    isAd(reel: LocatedReel, page: PageView): boolean {
        if (reel.container.matches(AD_MARKS) || reel.container.querySelector(AD_MARKS) !== null) return true;
        if (reel.video.closest(".ad-showing, .ad-interrupting") !== null) return true;
        if (page.document.querySelector(PLAYER_IN_AD) !== null) return true;
        for (const overlay of reel.container.querySelectorAll(PAID_PROMOTION)) {
            if (page.isVisible(overlay)) return true;
        }
        return false;
    },

    read(reel: LocatedReel, page: PageView): ReelRead {
        const { container } = reel;
        const title = container.querySelector(TITLE);
        let caption = title === null ? "" : captionText(title);
        // The description the person opened, when it's on screen and longer than the title.
        const panel = page.document.querySelector(DESCRIPTION_PANEL);
        if (panel !== null && page.isVisible(panel)) {
            const body = panel.querySelector(DESCRIPTION_BODY);
            const description = body === null ? "" : captionText(body);
            if (description.length > caption.length) caption = description;
        }
        const linked = [...container.querySelectorAll(TAG_LINKS)].map((link) => tidy(visibleText(link).text));
        const music = container.querySelector(MUSIC);
        return {
            creator: creatorOf(container),
            caption,
            hashtags: mergeHashtags(hashtagsIn(caption), linked.flatMap(hashtagsIn)),
            music: music === null ? "" : tidy(visibleText(music).text),
        };
    },
};
