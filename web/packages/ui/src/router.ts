// A small path router: real URLs, with in-app links handled without a page load.

import { useEffect, useState } from "preact/hooks";

export type Screen =
    | { readonly name: "home" }
    | { readonly name: "ask"; readonly query: string }
    | { readonly name: "cards"; readonly kind: string | null }
    | { readonly name: "card"; readonly id: string }
    | { readonly name: "mirror" }
    | { readonly name: "challenge" }
    | { readonly name: "privacy" }
    | { readonly name: "not-found" };

export function parseScreen(pathname: string, search: string): Screen {
    const params = new URLSearchParams(search);
    const parts = pathname.split("/").filter((part) => part !== "");
    const [first, second] = parts;
    if (first === undefined) return { name: "home" };
    if (parts.length === 1) {
        switch (first) {
            case "ask":
                return { name: "ask", query: params.get("q") ?? "" };
            case "cards":
                return { name: "cards", kind: params.get("kind") };
            case "mirror":
                return { name: "mirror" };
            case "challenge":
                return { name: "challenge" };
            case "privacy":
                return { name: "privacy" };
            default:
                return { name: "not-found" };
        }
    }
    if (first === "cards" && second !== undefined && parts.length === 2) {
        return { name: "card", id: decodeURIComponent(second) };
    }
    return { name: "not-found" };
}

const NAVIGATE = "munin:navigate";

let navigated = false;

/** True once the person has moved within the app, as opposed to having just loaded the page. */
export function arrivedByNavigation(): boolean {
    return navigated;
}

export function navigate(href: string, replace = false): void {
    navigated = true;
    if (replace) history.replaceState(null, "", href);
    else history.pushState(null, "", href);
    window.dispatchEvent(new Event(NAVIGATE));
}

/** Handles a click on an in-app link, leaving modified clicks (new tab and so on) to the browser. */
export function onLinkClick(event: MouseEvent, href: string): void {
    if (event.defaultPrevented || event.button !== 0) return;
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigate(href);
}

function currentScreen(): Screen {
    return parseScreen(location.pathname, location.search);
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
        window.addEventListener(NAVIGATE, update);
        return () => {
            window.removeEventListener("popstate", onHistory);
            window.removeEventListener(NAVIGATE, update);
        };
    }, []);
    return screen;
}
