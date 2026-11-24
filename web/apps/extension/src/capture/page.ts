// How the capture code sees a page's layout. It's an interface so that the adapters run as pure functions over a DOM
// fixture, which has no layout of its own.

export interface Box {
    readonly left: number;
    readonly top: number;
    readonly width: number;
    readonly height: number;
}

export interface PageView {
    readonly document: Document;
    readonly viewportWidth: number;
    readonly viewportHeight: number;
    box(element: Element): Box;
    /** Rendered, not hidden by CSS, and at least partly on screen. */
    isVisible(element: Element): boolean;
}

export function livePage(win: Window): PageView {
    return {
        document: win.document,
        get viewportWidth() {
            return win.innerWidth;
        },
        get viewportHeight() {
            return win.innerHeight;
        },
        box(element) {
            const { left, top, width, height } = element.getBoundingClientRect();
            return { left, top, width, height };
        },
        isVisible(element) {
            const rect = element.getBoundingClientRect();
            if (rect.width <= 0 || rect.height <= 0) return false;
            if (rect.bottom <= 0 || rect.right <= 0) return false;
            if (rect.top >= win.innerHeight || rect.left >= win.innerWidth) return false;
            return element.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true });
        },
    };
}

export function anyVisible(page: PageView, selector: string): boolean {
    for (const element of page.document.querySelectorAll(selector)) {
        if (page.isVisible(element)) return true;
    }
    return false;
}

// A short-form player fills the height of the window. Anything under this share of it is a preview or a thumbnail.
const MIN_VIEWPORT_SHARE = 0.4;

/** The video that fills the most of the window's height, if one fills enough of it to be the player. */
export function dominantVideo(page: PageView, videos: Iterable<HTMLVideoElement>): HTMLVideoElement | null {
    let best: HTMLVideoElement | null = null;
    let bestHeight = 0;
    for (const video of videos) {
        if (!page.isVisible(video)) continue;
        const box = page.box(video);
        const onScreen = Math.min(box.top + box.height, page.viewportHeight) - Math.max(box.top, 0);
        if (onScreen > bestHeight) {
            best = video;
            bestHeight = onScreen;
        }
    }
    return bestHeight >= page.viewportHeight * MIN_VIEWPORT_SHARE ? best : null;
}
