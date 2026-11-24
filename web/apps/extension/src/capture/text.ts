// Reading words off a page without changing it. Everything here is Unicode-aware, so Hindi, Arabic or Korean captions
// and hashtags come through whole.

// The elements that are controls, not content: a caption's "more" is one of these in every interface language.
const CONTROLS = 'button, [role="button"], tp-yt-paper-button';
const NOT_TEXT = "script, style, svg, template, noscript";

export interface VisibleText {
    readonly text: string;
    /** A control sat inside the text, which is how a truncated caption shows its "more". */
    readonly hadControl: boolean;
}

/** The text of an element, leaving out its controls. */
export function visibleText(root: Element): VisibleText {
    let text = "";
    let hadControl = false;
    const walk = (node: Node): void => {
        for (const child of node.childNodes) {
            if (child.nodeType === 3) {
                text += child.nodeValue ?? "";
            } else if (child.nodeType === 1) {
                const element = child as Element;
                if (element.matches(CONTROLS)) {
                    hadControl = true;
                } else if (element.tagName === "BR") {
                    text += "\n";
                } else if (!element.matches(NOT_TEXT)) {
                    walk(element);
                }
            }
        }
    };
    walk(root);
    return { text, hadControl };
}

/** Evens out whitespace and keeps line breaks, in Unicode's composed form. */
export function tidy(text: string): string {
    return text
        .normalize("NFC")
        .replace(/\r\n?/gu, "\n")
        .split("\n")
        .map((line) => line.replace(/[\p{Zs}\t]+/gu, " ").trim())
        .join("\n")
        .replace(/\n{3,}/gu, "\n\n")
        .trim();
}

const TRUNCATION = /\s*(?:…|\.{3})$/u;

/** A caption's text, with the tail a truncated caption ends in (the ellipsis before its "more") removed. */
export function captionText(element: Element): string {
    const { text, hadControl } = visibleText(element);
    const clean = tidy(text);
    return hadControl ? clean.replace(TRUNCATION, "").trimEnd() : clean;
}

const HASHTAG = /(?<![\p{L}\p{M}\p{N}_])#[\p{L}\p{M}\p{N}_]+/gu;

/** The hashtags in a text, whatever its script. */
export function hashtagsIn(text: string): string[] {
    return text.match(HASHTAG) ?? [];
}

/** Joins hashtag lists, keeping the first spelling of each and treating case as the same tag. */
export function mergeHashtags(...lists: readonly (readonly string[])[]): string[] {
    const seen = new Map<string, string>();
    for (const tag of lists.flat()) {
        const key = tag.toLocaleLowerCase("en-US");
        if (!seen.has(key)) seen.set(key, tag);
    }
    return [...seen.values()];
}
