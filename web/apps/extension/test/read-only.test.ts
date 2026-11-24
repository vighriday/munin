// The capture code's first promise is that it only reads. This scans its source for anything that would act on a page,
// so that breaking the promise fails the build rather than waiting for someone to notice.

import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, test } from "vitest";

const CAPTURE_DIR = new URL("../src/capture/", import.meta.url);

const FORBIDDEN: readonly (readonly [string, RegExp])[] = [
    ["clicking", /\.click\s*\(/u],
    ["moving focus", /\.(?:focus|blur)\s*\(/u],
    ["selecting text", /\.select\s*\(|\.setSelectionRange\s*\(|getSelection\s*\(/u],
    ["scrolling", /\.scroll(?:To|By|IntoView|IntoViewIfNeeded)?\s*\(/u],
    ["setting a scroll offset", /\.scroll(?:Top|Left)\s*=[^=]/u],
    ["dispatching events", /dispatchEvent|\.initEvent\s*\(/u],
    ["creating events", /new\s+[A-Za-z]*Event\s*\(/u],
    ["typing", /execCommand|\.setRangeText\s*\(/u],
    ["submitting", /\.(?:submit|requestSubmit|reset)\s*\(/u],
    ["controlling the player", /\.(?:play|pause|load|fastSeek|requestFullscreen|requestPictureInPicture)\s*\(/u],
    ["setting player state", /\.(?:currentTime|volume|muted|playbackRate|loop|paused|src)\s*=[^=]/u],
    [
        "changing the tree",
        /\.(?:append|prepend|appendChild|insertBefore|insertAdjacent[A-Za-z]*|replaceChild|replaceChildren|replaceWith|removeChild|remove|after|before|attachShadow)\s*\(/u,
    ],
    ["creating nodes", /\.(?:createElement|createTextNode|createDocumentFragment|cloneNode|importNode)/u],
    ["changing attributes", /\.(?:setAttribute|setAttributeNS|removeAttribute|toggleAttribute)\s*\(/u],
    ["changing classes or styles", /\.classList\b|\.style\b|\.dataset\b/u],
    ["writing content", /\.(?:innerHTML|outerHTML|innerText|outerText|textContent|nodeValue|value|checked)\s*=[^=]/u],
    ["writing the document", /document\.(?:write|writeln|open|close)\s*\(/u],
    ["navigating", /history\.(?:pushState|replaceState|back|forward|go)|location\.(?:assign|replace|reload)/u],
    ["setting the address", /location(?:\.href)?\s*=[^=]/u],
    ["opening windows", /window\.open\s*\(/u],
    ["using the page's storage", /\b(?:localStorage|sessionStorage|indexedDB)\b|document\.cookie/u],
    ["making requests", /\bfetch\s*\(|XMLHttpRequest|sendBeacon|WebSocket|EventSource/u],
    ["running strings as code", /\beval\s*\(|new\s+Function\s*\(/u],
];

function violations(source: string): string[] {
    return FORBIDDEN.filter(([, pattern]) => pattern.test(source)).map(([name]) => name);
}

const files = readdirSync(CAPTURE_DIR).filter((name) => name.endsWith(".ts"));

describe("the capture source only reads", () => {
    test("the scan covers the capture code", () => {
        expect(files).toEqual(
            expect.arrayContaining(["content.ts", "gate.ts", "instagram.ts", "runner.ts", "text.ts", "youtube.ts"]),
        );
    });

    test.each(files)("%s doesn't act on the page", (file) => {
        const source = readFileSync(join(CAPTURE_DIR.pathname.replace(/^\/([A-Za-z]:)/u, "$1"), file), "utf8");
        expect(violations(source)).toEqual([]);
    });

    test.each([
        ["element.click()"],
        ["input.focus()"],
        ["node.scrollIntoView()"],
        ["list.scrollTop = 10"],
        ["el.dispatchEvent(new MouseEvent('click'))"],
        ["video.pause()"],
        ["video.currentTime = 0"],
        ["el.remove()"],
        ["el.setAttribute('a', 'b')"],
        ["el.textContent = 'x'"],
        ["el.classList.add('x')"],
        ["el.style.display = 'none'"],
        ["history.pushState(null, '', '/x')"],
        ["localStorage.setItem('a', 'b')"],
        ["document.createElement('div')"],
    ])("the scan would catch %s", (line) => {
        expect(violations(line)).not.toEqual([]);
    });
});
