// DOM fixtures for the adapters. They are written by hand from what the desktop sites are known to render, so they prove
// the adapters' logic, not that the live sites still look like this.

import { JSDOM } from "jsdom";
import type { Box, PageView } from "../src/capture/page.ts";

export const SHORT_URL = "https://www.youtube.com/shorts/abcDEF12345";
export const REEL_URL = "https://www.instagram.com/reels/CxYzAbC12_d/";
const VIEWPORT = { width: 1280, height: 800 };

function boxOf(element: Element): Box {
    const raw = element.getAttribute("data-box");
    if (raw === null) return { left: 0, top: 0, width: 100, height: 100 };
    const [left = 0, top = 0, width = 0, height = 0] = raw.split(" ").map(Number);
    return { left, top, width, height };
}

/** A page over a fixture: `data-box="left top width height"` is its layout, and `hidden` hides. */
export function pageFrom(html: string, url: string = SHORT_URL): PageView {
    const { document } = new JSDOM(`<!doctype html><html><body>${html}</body></html>`, { url }).window;
    return {
        document,
        viewportWidth: VIEWPORT.width,
        viewportHeight: VIEWPORT.height,
        box: boxOf,
        isVisible(element) {
            for (let node: Element | null = element; node !== null; node = node.parentElement) {
                if (node.hasAttribute("hidden")) return false;
            }
            const box = boxOf(element);
            return box.width > 0 && box.height > 0;
        },
    };
}

export interface ShortOptions {
    readonly title?: string;
    readonly channel?: string;
    readonly music?: string;
    /** Added to the page, outside the player. */
    readonly page?: string;
    /** Added inside the active reel. */
    readonly inReel?: string;
    readonly playerClass?: string;
    readonly videoBox?: string;
    readonly active?: boolean;
    readonly furniture?: boolean;
    readonly noVideo?: boolean;
    readonly hiddenPage?: boolean;
}

/** A YouTube Short as the desktop site renders it. */
export function shortHtml(options: ShortOptions = {}): string {
    const {
        title = 'Best dal in ten minutes <a href="/hashtag/dal">#dal</a>',
        channel = '<a href="/@homecook/shorts">@homecook</a>',
        music = '<a href="/source/123/shorts">Original sound - homecook</a>',
        page = "",
        inReel = "",
        playerClass = "html5-video-player",
        videoBox = "400 60 400 720",
        active = true,
        furniture = true,
        noVideo = false,
        hiddenPage = false,
    } = options;
    const video = noVideo ? "" : `<video data-box="${videoBox}"></video>`;
    const panel = furniture
        ? `<ytd-reel-player-overlay-renderer>
            <yt-reel-metapanel-view-model>
              <yt-reel-channel-bar-view-model>${channel}</yt-reel-channel-bar-view-model>
              <yt-shorts-video-title-view-model><h2><span>${title}</span></h2></yt-shorts-video-title-view-model>
              <reel-sound-metadata-view-model>${music}</reel-sound-metadata-view-model>
            </yt-reel-metapanel-view-model>
            <div id="actions"><button>Like</button></div>
          </ytd-reel-player-overlay-renderer>`
        : "";
    return `<ytd-masthead><input id="search" type="text" /></ytd-masthead>
      <ytd-shorts data-box="0 56 1280 744" ${hiddenPage ? "hidden" : ""}>
        <ytd-reel-video-renderer ${active ? "is-active" : ""}>
          <div id="player-container"><div id="shorts-player" class="${playerClass}">${video}</div></div>
          ${panel}
          ${inReel}
        </ytd-reel-video-renderer>
        <ytd-reel-video-renderer><video data-box="400 900 400 720"></video></ytd-reel-video-renderer>
      </ytd-shorts>
      ${page}`;
}

export interface ReelOptions {
    readonly caption?: string;
    readonly creator?: string;
    readonly audio?: string;
    readonly page?: string;
    readonly inReel?: string;
    readonly videoBox?: string;
    readonly noMain?: boolean;
    readonly noCreator?: boolean;
    readonly noVideo?: boolean;
    readonly sharedParent?: boolean;
}

/** An Instagram full-page reel as the desktop site renders it. */
export function reelHtml(options: ReelOptions = {}): string {
    const {
        caption = 'Crispy chickpeas, ready in 20 <a href="/explore/tags/snack/">#snack</a>',
        creator = '<a href="/ravi.cooks/">ravi.cooks</a>',
        audio = '<a href="/reels/audio/1234567/">Original audio</a>',
        page = "",
        inReel = "",
        videoBox = "400 0 450 800",
        noMain = false,
        noCreator = false,
        noVideo = false,
        sharedParent = false,
    } = options;
    const video = noVideo ? "" : `<video data-box="${videoBox}"></video>`;
    const reel = `<div class="reel">
        <div class="clip">${video}${sharedParent ? `<video data-box="400 900 450 800"></video>` : ""}</div>
        <div class="overlay">
          ${noCreator ? "" : creator}
          <span dir="auto">${caption}</span>
          ${audio}
          <div role="button" tabindex="0">Follow</div>
          ${inReel}
        </div>
      </div>`;
    const wrapped = noMain ? `<div>${reel}</div>` : `<main role="main">${reel}</main>`;
    return `<nav role="navigation"><a href="/">Home</a><a href="/direct/inbox/">Messages</a></nav>${wrapped}${page}`;
}
