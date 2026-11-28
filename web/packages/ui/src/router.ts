// A small router that keeps what the person is doing out of every request. Screens live in the URL's fragment, which
// browsers never send, and a typed question lives only in the history entry's state, so a reload or a restored tab asks
// the server for "/" and nothing else.

import { useEffect, useState } from "preact/hooks";

export type Screen =
    | { readonly name: "home" }
    | { readonly name: "ask"; readonly query: string }
    | { readonly name: "cards"; readonly kind: string | null }
    | { readonly name: "card"; readonly id: string }
    | { readonly name: "mirror" }
    | { readonly name: "challenge" }
    | { readonly name: "privacy"; readonly section: "engines" | null }
    | { readonly name: "not-found" };

function questionIn(state: unknown): string {
    if (typeof state !== "object" || state === null || !("question" in state)) return "";
    return typeof state.question === "string" ? state.question : "";
}

let base = "/";

/**
 * Sets the directory the app is served from: "/app/" on the hosted site, where the landing page owns "/". The
 * extension and the tests keep the default, "/".
 */
export function setAppBase(path: string): void {
    base = path.endsWith("/") ? path : `${path}/`;
}

export function parseScreen(pathname: string, hash: string, state: unknown = null): Screen {
    if (pathname !== base && pathname !== `${base}index.html`) return { name: "not-found" };
    const [path = "/", search = ""] = hash.replace(/^#/u, "").split("?");
    const parts = path.split("/").filter((part) => part !== "");
    const [first, second] = parts;
    if (first === undefined) return { name: "home" };
    if (parts.length === 1) {
        switch (first) {
            case "ask":
                return { name: "ask", query: questionIn(state) };
            case "cards":
                return { name: "cards", kind: new URLSearchParams(search).get("kind") };
            case "mirror":
                return { name: "mirror" };
            case "challenge":
                return { name: "challenge" };
            case "privacy":
                return { name: "privacy", section: null };
            default:
                return { name: "not-found" };
        }
    }
    if (parts.length === 2 && second !== undefined) {
        if (first === "cards") return { name: "card", id: decodeURIComponent(second) };
        if (first === "privacy" && second === "engines") return { name: "privacy", section: "engines" };
    }
    return { name: "not-found" };
}

const NAVIGATE = "munin:navigate";

let navigated = false;

/** True once the person has moved within the app, as opposed to having just loaded the page. */
export function arrivedByNavigation(): boolean {
    return navigated;
}

/** The page that holds the app: its directory on the site, and "/index.html" in the extension, which has no directory index. */
export function appRoot(): string {
    const page = `${base}index.html`;
    return typeof location !== "undefined" && location.pathname === page ? page : base;
}

/** The real URL of an in-app path. */
export function linkHref(path: string): string {
    return `${appRoot()}#${path}`;
}

/** Goes to an in-app path. A question travels in the history entry, never in the URL. */
export function navigate(path: string, question?: string): void {
    if (location.pathname !== appRoot()) {
        location.assign(linkHref(path));
        return;
    }
    navigated = true;
    history.pushState(question === undefined ? null : { question }, "", linkHref(path));
    window.dispatchEvent(new Event(NAVIGATE));
}

/** Handles a click on an in-app link, leaving modified clicks (new tab and so on) to the browser. */
export function onLinkClick(event: MouseEvent, path: string): void {
    if (event.defaultPrevented || event.button !== 0) return;
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigate(path);
}

function currentScreen(): Screen {
    return parseScreen(location.pathname, location.hash, history.state);
}

/** The screen for the current URL, updated on every navigation. */
export function useScreen(): Screen {
    const [screen, setScreen] = useState(currentScreen);
    useEffect(() => {
        const update = (): void => {
            setScreen(currentScreen());
        };
        const onHistory = (): void => {
            navigated = true;
            update();
        };
        window.addEventListener("popstate", onHistory);
        window.addEventListener("hashchange", onHistory);
        window.addEventListener(NAVIGATE, update);
        return () => {
            window.removeEventListener("popstate", onHistory);
            window.removeEventListener("hashchange", onHistory);
            window.removeEventListener(NAVIGATE, update);
        };
    }, []);
    return screen;
}
