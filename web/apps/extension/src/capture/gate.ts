// Deny before allow. A page is read only after every refusal has been checked and two independent signals agree that it
// is a player. Each rule looks at structure (elements, roles, links), never at words, so it holds in any interface
// language and an ordinary caption can't trip it.

import type { Platform } from "./address.ts";
import type { ReelRead, Refusal } from "../messages.ts";
import { anyVisible, type PageView } from "./page.ts";

/** The player that was found, and the part of the page that belongs to this reel. */
export interface LocatedReel {
    readonly video: HTMLVideoElement;
    readonly container: Element;
}

export type Verdict =
    | { readonly kind: "player"; readonly reel: LocatedReel }
    | { readonly kind: "refused"; readonly refusal: Refusal }
    | { readonly kind: "ad" }
    | { readonly kind: "unknown" }
    /** The tab isn't on screen: nothing is assessed or read, and it says nothing about the site. */
    | { readonly kind: "hidden" };

/** One site's knowledge of its own pages. */
export interface SiteAdapter {
    readonly platform: Platform;
    /** A refusal only this site's structure can show, such as its comments panel. */
    refusal(page: PageView): Refusal | null;
    /** The player, or `null` unless two independent signals agree on it. */
    locate(page: PageView): LocatedReel | null;
    /** Whether the located reel is an ad or sponsored. */
    isAd(reel: LocatedReel, page: PageView): boolean;
    /** The visible words of the reel. */
    read(reel: LocatedReel, page: PageView): ReelRead;
}

const DIALOGS = 'dialog[open], [role="dialog"], [role="alertdialog"], [aria-modal="true"]';
const MENUS = '[role="menu"], [role="listbox"], tp-yt-iron-dropdown, ytd-menu-popup-renderer';
const TEXT_INPUT_TYPES = ["text", "search", "email", "url", "tel", "password", "number"];
const EDITABLE = [
    "textarea",
    '[contenteditable=""]',
    '[contenteditable="true"]',
    '[contenteditable="plaintext-only"]',
    '[role="textbox"]',
    '[role="searchbox"]',
    '[role="combobox"]',
    "input:not([type])",
    ...TEXT_INPUT_TYPES.map((type) => `input[type="${type}"]`),
].join(", ");

// The bar every page of a site carries. Its search box is always there and means nothing until it has focus.
const SITE_CHROME = 'header, nav, [role="banner"], [role="navigation"], ytd-masthead, #masthead-container';

function focusedElement(doc: Document): Element | null {
    let active = doc.activeElement;
    while (active?.shadowRoot?.activeElement) active = active.shadowRoot.activeElement;
    return active;
}

/** The refusals that hold on every site: an open dialog, or text being entered. */
export function commonRefusal(page: PageView): Refusal | null {
    if (anyVisible(page, DIALOGS)) return "dialog";
    if (focusedElement(page.document)?.matches(EDITABLE) === true) return "text-entry";
    for (const element of page.document.querySelectorAll(EDITABLE)) {
        if (element.closest(SITE_CHROME) === null && page.isVisible(element)) return "text-entry";
    }
    return null;
}

/** True while a menu or popup is over the page: the clock keeps running, but nothing is read from it. */
export function menuOpen(page: PageView): boolean {
    return anyVisible(page, MENUS);
}

/** Decides what a page is, refusals first. */
export function assess(adapter: SiteAdapter, page: PageView): Verdict {
    const refusal = commonRefusal(page) ?? adapter.refusal(page);
    if (refusal !== null) return { kind: "refused", refusal };
    const reel = adapter.locate(page);
    if (reel === null) return { kind: "unknown" };
    if (adapter.isAd(reel, page)) return { kind: "ad" };
    return { kind: "player", reel };
}
