import { describe, expect, test } from "vitest";
import { assess, menuOpen, type LocatedReel, type SiteAdapter, type Verdict } from "../src/capture/gate.ts";
import { instagramAdapter } from "../src/capture/instagram.ts";
import type { PageView } from "../src/capture/page.ts";
import { isSponsoredLabel } from "../src/capture/sponsored.ts";
import { youtubeAdapter } from "../src/capture/youtube.ts";
import { pageFrom, REEL_URL, reelHtml, shortHtml, type ReelOptions, type ShortOptions } from "./fixtures.ts";

const short = (options?: ShortOptions): PageView => pageFrom(shortHtml(options));
const reel = (options?: ReelOptions): PageView => pageFrom(reelHtml(options), REEL_URL);

function player(adapter: SiteAdapter, page: PageView): LocatedReel {
    const verdict = assess(adapter, page);
    if (verdict.kind !== "player") throw new Error(`expected a player, got ${verdict.kind}`);
    return verdict.reel;
}

const refused = (refusal: string): Verdict => ({ kind: "refused", refusal }) as Verdict;

describe("YouTube Shorts", () => {
    test("a Short is a player, even with the site's search box on screen", () => {
        const located = player(youtubeAdapter, short());
        expect(located.video.getAttribute("data-box")).toBe("400 60 400 720");
    });

    describe("needs two independent signals", () => {
        test.each<[string, ShortOptions]>([
            ["no Shorts page", { hiddenPage: true }],
            ["no active reel", { active: false }],
            ["no video", { noVideo: true }],
            ["a video too small to be the player", { videoBox: "10 10 120 200" }],
            ["a video off screen", { videoBox: "400 900 400 720" }],
            ["no reel furniture around the video", { furniture: false }],
        ])("%s is an unknown page", (_name, options) => {
            expect(assess(youtubeAdapter, short(options))).toEqual({ kind: "unknown" });
        });

        test("a page with none of this is unknown", () => {
            const page = pageFrom('<div id="content"><video data-box="0 0 1280 720"></video></div>');
            expect(assess(youtubeAdapter, page)).toEqual({ kind: "unknown" });
        });
    });

    describe("refuses", () => {
        test("while the comments panel is open", () => {
            const open = short({
                page: `<ytd-engagement-panel-section-list-renderer target-id="engagement-panel-comments-section"
                         visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"></ytd-engagement-panel-section-list-renderer>`,
            });
            expect(assess(youtubeAdapter, open)).toEqual(refused("comments"));
        });

        test("not for a comments panel that's closed", () => {
            const closed = short({
                page: `<ytd-engagement-panel-section-list-renderer target-id="engagement-panel-comments-section"
                         visibility="ENGAGEMENT_PANEL_VISIBILITY_HIDDEN"></ytd-engagement-panel-section-list-renderer>`,
            });
            expect(assess(youtubeAdapter, closed).kind).toBe("player");
        });

        test("while comments are on screen in any form", () => {
            const page = short({ page: "<ytd-comment-thread-renderer></ytd-comment-thread-renderer>" });
            expect(assess(youtubeAdapter, page)).toEqual(refused("comments"));
        });

        test("not for comments rendered on a page that's hidden", () => {
            const page = short({ page: "<div hidden><ytd-comments></ytd-comments></div>" });
            expect(assess(youtubeAdapter, page).kind).toBe("player");
        });

        test("while a dialog is open", () => {
            for (const dialog of [
                '<div role="dialog"></div>',
                '<div role="alertdialog"></div>',
                '<div aria-modal="true"></div>',
                "<dialog open></dialog>",
            ]) {
                expect(assess(youtubeAdapter, short({ page: dialog }))).toEqual(refused("dialog"));
            }
        });

        test("not for a dialog that's closed", () => {
            expect(assess(youtubeAdapter, short({ page: '<div role="dialog" hidden></div>' })).kind).toBe("player");
        });

        test("while the search box has focus", () => {
            const page = short();
            page.document.querySelector<HTMLInputElement>("#search")?.focus();
            expect(assess(youtubeAdapter, page)).toEqual(refused("text-entry"));
        });

        test.each([
            "<textarea></textarea>",
            '<div contenteditable="true"></div>',
            '<div contenteditable=""></div>',
            '<div role="textbox"></div>',
            '<input type="text" />',
            "<input />",
        ])("while a text field is open: %s", (field) => {
            expect(assess(youtubeAdapter, short({ page: field }))).toEqual(refused("text-entry"));
        });

        test("not for a checkbox", () => {
            expect(assess(youtubeAdapter, short({ page: '<input type="checkbox" />' })).kind).toBe("player");
        });
    });

    describe("ads", () => {
        test.each<[string, ShortOptions]>([
            ["an ad slot in the reel", { inReel: "<ytd-ad-slot-renderer></ytd-ad-slot-renderer>" }],
            ["an in-feed ad", { inReel: "<ytd-in-feed-ad-layout-renderer></ytd-in-feed-ad-layout-renderer>" }],
            ["a player showing an ad", { playerClass: "html5-video-player ad-showing" }],
            ["an interrupting ad", { playerClass: "html5-video-player ad-interrupting" }],
            ["an ad badge", { inReel: '<div class="yt-badge-shape--ad"></div>' }],
            ["a paid-promotion overlay", { inReel: '<div class="ytp-paid-content-overlay"></div>' }],
        ])("%s is an ad", (_name, options) => {
            expect(assess(youtubeAdapter, short(options))).toEqual({ kind: "ad" });
        });

        test("an ad slot queued for a later reel doesn't make this one an ad", () => {
            const html = shortHtml().replace(
                '<ytd-reel-video-renderer><video data-box="400 900 400 720"></video>',
                '<ytd-reel-video-renderer><ytd-ad-slot-renderer></ytd-ad-slot-renderer><video data-box="400 900 400 720"></video>',
            );
            expect(assess(youtubeAdapter, pageFrom(html)).kind).toBe("player");
        });

        test("a hidden paid-promotion overlay is nothing", () => {
            const page = short({ inReel: '<div class="ytp-paid-content-overlay" hidden></div>' });
            expect(assess(youtubeAdapter, page).kind).toBe("player");
        });
    });

    describe("reads", () => {
        test("creator, caption, hashtags and music", () => {
            const page = short();
            expect(youtubeAdapter.read(player(youtubeAdapter, page), page)).toEqual({
                creator: "@homecook",
                caption: "Best dal in ten minutes #dal",
                hashtags: ["#dal"],
                music: "Original sound - homecook",
            });
        });

        test("a Hindi caption and hashtag whole", () => {
            const page = short({
                title: 'दाल तड़का घर पर <a href="/hashtag/घरकाखाना">#घरकाखाना</a> #दाल_तड़का',
                channel: '<a href="/@%E0%A4%A6%E0%A4%BE%E0%A4%B2/shorts">@दाल</a>',
            });
            const read = youtubeAdapter.read(player(youtubeAdapter, page), page);
            expect(read.caption).toBe("दाल तड़का घर पर #घरकाखाना #दाल_तड़का");
            expect(read.hashtags).toEqual(["#घरकाखाना", "#दाल_तड़का"]);
            expect(read.creator).toBe("@दाल");
        });

        test("a channel link with no text gives the handle from its address", () => {
            const page = short({ channel: '<a href="/@%E0%A4%A6%E0%A4%BE%E0%A4%B2/shorts"><img /></a>' });
            expect(youtubeAdapter.read(player(youtubeAdapter, page), page).creator).toBe("@दाल");
        });

        test("a mention in the title is not the creator", () => {
            const page = short({ channel: "", title: 'with <a href="/@friend">@friend</a> today' });
            expect(youtubeAdapter.read(player(youtubeAdapter, page), page).creator).toBe("");
        });

        test("the description the person opened, when it's longer than the title", () => {
            const page = short({
                page: `<ytd-engagement-panel-section-list-renderer target-id="engagement-panel-structured-description"
                         visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED">
                         <ytd-text-inline-expander><yt-attributed-string>Best dal in ten minutes #dal: soak the lentils,
                         then temper with cumin.</yt-attributed-string>
                         <tp-yt-paper-button id="collapse">Show less</tp-yt-paper-button></ytd-text-inline-expander>
                       </ytd-engagement-panel-section-list-renderer>`,
            });
            const { caption } = youtubeAdapter.read(player(youtubeAdapter, page), page);
            expect(caption).toContain("temper with cumin.");
            expect(caption).not.toContain("Show less");
        });

        test("a closed description panel isn't read", () => {
            const page = short({
                page: `<ytd-engagement-panel-section-list-renderer target-id="engagement-panel-structured-description"
                         visibility="ENGAGEMENT_PANEL_VISIBILITY_HIDDEN">
                         <ytd-text-inline-expander><yt-attributed-string>Not on screen, and much longer than the
                         title of this Short.</yt-attributed-string></ytd-text-inline-expander>
                       </ytd-engagement-panel-section-list-renderer>`,
            });
            expect(youtubeAdapter.read(player(youtubeAdapter, page), page).caption).toBe(
                "Best dal in ten minutes #dal",
            );
        });
    });
});

describe("Instagram Reels", () => {
    test("a reel is a player, with the site's message link in its bar", () => {
        expect(assess(instagramAdapter, reel()).kind).toBe("player");
    });

    describe("needs two independent signals", () => {
        test.each<[string, ReelOptions]>([
            ["no main landmark", { noMain: true }],
            ["no video", { noVideo: true }],
            ["a small video", { videoBox: "10 10 120 200" }],
            ["no creator near the video", { noCreator: true }],
            ["two videos with one creator link", { sharedParent: true, noCreator: true }],
        ])("%s is an unknown page", (_name, options) => {
            expect(assess(instagramAdapter, reel(options))).toEqual({ kind: "unknown" });
        });

        test("a creator link elsewhere in the main landmark isn't around this video", () => {
            const html = reelHtml({ noCreator: true }).replace(
                "</main>",
                '<aside><a href="/someone.else/">someone.else</a></aside></main>',
            );
            expect(assess(instagramAdapter, pageFrom(html, REEL_URL))).toEqual({ kind: "unknown" });
        });

        test("site links aren't mistaken for a creator", () => {
            for (const creator of [
                '<a href="/explore/">Explore</a>',
                '<a href="/reels/">Reels</a>',
                '<a href="/direct/inbox/">Messages</a>',
                '<a href="https://example.com/">Elsewhere</a>',
                '<a href="/p/CxYzAbC12_d/">Post</a>',
            ]) {
                expect(assess(instagramAdapter, reel({ creator })).kind).toBe("unknown");
            }
        });
    });

    describe("refuses", () => {
        test("while a comment list is on screen", () => {
            const page = reel({ inReel: '<a href="/reel/CxYzAbC12_d/c/18012345678/">2d</a>' });
            expect(assess(instagramAdapter, page)).toEqual(refused("comments"));
        });

        test("while a comment composer is open", () => {
            const page = reel({ page: '<aside><form><textarea aria-label="x"></textarea></form></aside>' });
            expect(assess(instagramAdapter, page)).toEqual(refused("text-entry"));
        });

        test("while a conversation list is open", () => {
            const page = reel({ page: '<aside><a href="/direct/t/1234567890/">Asha</a></aside>' });
            expect(assess(instagramAdapter, page)).toEqual(refused("messages"));
        });

        test("while a message is being written", () => {
            const page = reel({ page: '<aside><div role="textbox" contenteditable="true"></div></aside>' });
            expect(assess(instagramAdapter, page)).toEqual(refused("text-entry"));
        });

        test("while a dialog is open", () => {
            const page = reel({ page: '<div role="dialog"></div>' });
            expect(assess(instagramAdapter, page)).toEqual(refused("dialog"));
        });
    });

    describe("ads", () => {
        test.each([
            '<a href="https://l.instagram.com/?u=https%3A%2F%2Fshop.example">Shop now</a>',
            '<a href="https://l.facebook.com/l.php?u=x">Learn more</a>',
            '<a href="/ads/about/">Why this ad</a>',
            "<span>Sponsored</span>",
            "<span>प्रायोजित</span>",
            "<span>Patrocinado</span>",
            "<span>广告</span>".replace("广告", "広告"),
            "<span>Paid partnership</span>",
        ])("%s is an ad", (mark) => {
            expect(assess(instagramAdapter, reel({ inReel: mark }))).toEqual({ kind: "ad" });
        });

        test("a caption about a sponsor isn't an ad", () => {
            const caption = "This reel is not sponsored. Sponsored posts are everywhere, and I said no to one.";
            expect(assess(instagramAdapter, reel({ caption })).kind).toBe("player");
        });

        test("a caption that is one word from the label list isn't an ad", () => {
            expect(assess(instagramAdapter, reel({ caption: "Sponsored" })).kind).toBe("player");
        });

        test("a creator or a song called Sponsored isn't an ad", () => {
            const creator = '<a href="/sponsored/">sponsored</a>';
            const audio = '<a href="/reels/audio/99999/">Sponsored</a>';
            expect(assess(instagramAdapter, reel({ creator, audio })).kind).toBe("player");
        });

        test("the label check takes whole text only", () => {
            expect(isSponsoredLabel(" Sponsored ")).toBe(true);
            expect(isSponsoredLabel("Not sponsored")).toBe(false);
            expect(isSponsoredLabel("sponsored content from me")).toBe(false);
        });
    });

    describe("reads", () => {
        test("creator, caption, hashtags and music", () => {
            const page = reel();
            expect(instagramAdapter.read(player(instagramAdapter, page), page)).toEqual({
                creator: "ravi.cooks",
                caption: "Crispy chickpeas, ready in 20 #snack",
                hashtags: ["#snack"],
                music: "Original audio",
            });
        });

        test.each(["12.5K", "1.2M", "1,204", "3 M", "2,5 mil"])("a count of %s is never the caption", (count) => {
            const page = reel({ caption: "", inReel: `<span dir="auto">${count}</span>` });
            expect(instagramAdapter.read(player(instagramAdapter, page), page).caption).toBe("");
        });

        test("a timestamp is never the caption", () => {
            const page = reel({
                caption: "",
                inReel: '<time datetime="2026-11-01"><span dir="auto">2 days</span></time>',
            });
            expect(instagramAdapter.read(player(instagramAdapter, page), page).caption).toBe("");
        });

        test("a caption that starts with a number is still a caption", () => {
            const page = reel({ caption: "5 minute dal, no soaking" });
            expect(instagramAdapter.read(player(instagramAdapter, page), page).caption).toBe(
                "5 minute dal, no soaking",
            );
        });

        test("the creator from a reels-tab profile link", () => {
            const page = reel({ creator: '<a href="/ravi.cooks/reels/"><img /></a>' });
            expect(instagramAdapter.read(player(instagramAdapter, page), page).creator).toBe("ravi.cooks");
        });

        test("drops the truncated tail in any interface language", () => {
            for (const more of ["more", "और देखें", "más", "もっと見る", "더 보기"]) {
                const page = reel({
                    caption: `Crispy chickpeas, ready in… <span role="button" tabindex="0">${more}</span>`,
                });
                const { caption } = instagramAdapter.read(player(instagramAdapter, page), page);
                expect(caption).toBe("Crispy chickpeas, ready in");
            }
        });

        test("keeps an ellipsis the creator wrote, when nothing was cut off", () => {
            const page = reel({ caption: "Wait for it…" });
            expect(instagramAdapter.read(player(instagramAdapter, page), page).caption).toBe("Wait for it…");
        });

        test("keeps Arabic, Korean and Devanagari hashtags whole", () => {
            const page = reel({ caption: "الطبخ #طبخ_سهل 요리 #집밥 खाना #घर_का_खाना" });
            const { hashtags, caption } = instagramAdapter.read(player(instagramAdapter, page), page);
            expect(caption).toBe("الطبخ #طبخ_سهل 요리 #집밥 खाना #घर_का_खाना");
            expect(hashtags).toEqual(["#طبخ_سهل", "#집밥", "#घर_का_खाना"]);
        });
    });
});

describe("ordinary words in a caption", () => {
    const WORDS = "Seen on my story, sent to a friend: comment below, message me, reply, dialog, search and share";

    test("never refuse a Short", () => {
        const page = short({ title: WORDS });
        expect(assess(youtubeAdapter, page).kind).toBe("player");
        expect(youtubeAdapter.read(player(youtubeAdapter, page), page).caption).toBe(WORDS);
    });

    test("never refuse a reel", () => {
        const page = reel({ caption: WORDS });
        expect(assess(instagramAdapter, page).kind).toBe("player");
        expect(instagramAdapter.read(player(instagramAdapter, page), page).caption).toBe(WORDS);
    });

    test("work the same with the interface in another language", () => {
        const page = reel({
            caption: "देखा, भेजा, कहानी: टिप्पणी करें",
            audio: '<a href="/reels/audio/1234567/">मूल ऑडियो</a>',
        });
        expect(assess(instagramAdapter, page).kind).toBe("player");
    });
});

describe("menus", () => {
    test.each([
        '<div role="menu"></div>',
        '<div role="listbox"></div>',
        "<ytd-menu-popup-renderer></ytd-menu-popup-renderer>",
    ])("%s counts as a menu over the page, and isn't a refusal", (menu) => {
        const page = short({ page: menu });
        expect(menuOpen(page)).toBe(true);
        expect(assess(youtubeAdapter, page).kind).toBe("player");
    });

    test("a closed menu doesn't", () => {
        expect(menuOpen(short({ page: '<div role="menu" hidden></div>' }))).toBe(false);
    });
});
