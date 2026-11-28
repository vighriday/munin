// The site with a Firebase project, whose every endpoint is stubbed. Nothing here reaches a real service.

import { expect, test, type Page, type Route } from "@playwright/test";
import { askMunin, expectAccessible, failOnPageErrors, goTo, installFakeOnDeviceModel, startApp } from "./helpers.ts";

const AI_HOST = "firebasevertexai.googleapis.com";
const DAL_TRANSLATION =
    "An easy way to make dal tadka.\nIngredients: 1 cup dal, 2 tomatoes, 1 spoon cumin, 4 garlic cloves, 2 spoons ghee, salt.\nMethod:\n1. Cook the dal with turmeric and salt for 3 whistles.\n2. Fry cumin and garlic in ghee until golden.\n3. Add the tomatoes, soften them and mix the tempering into the dal.";

interface CloudLog {
    /** The body of every request to the AI endpoint. */
    readonly ai: string[];
    /** Every request to a host the test didn't stub. */
    readonly unexpected: string[];
}

function geminiBody(text: string): string {
    return JSON.stringify({
        candidates: [{ index: 0, finishReason: "STOP", content: { role: "model", parts: [{ text }] } }],
    });
}

function replyFor(body: string): string {
    if (body.includes("translate a short video")) {
        return JSON.stringify({
            sourceLanguage: "hi",
            englishText: DAL_TRANSLATION,
            notes: null,
        });
    }
    if (body.includes("summarize a short video")) {
        return JSON.stringify({ summary: "Crispy garlic chickpeas, roasted in the cloud.", topics: ["cooking"] });
    }
    if (body.includes("saved knowledge card")) return "Swap the paneer for firm tofu.";
    if (body.includes("knowledge card")) {
        return JSON.stringify({
            kind: "RECIPE",
            title: "Crispy garlic chickpeas",
            ingredients: ["1 can chickpeas"],
            steps: [],
            items: [],
            places: [],
            confidence: 0.9,
        });
    }
    if (body.includes("search plan")) {
        return JSON.stringify({
            keywords: ["dal"],
            expansions: [],
            creators: [],
            topics: [],
            kinds: [],
            timeWindow: "ANY",
            language: "en",
        });
    }
    if (body.includes("viewing week")) return "A week of recipes, from totals alone.";
    if (body.includes("changed in a person")) return "More recipes than last week.";
    return "Swap the paneer for firm tofu.";
}

/** Stubs every Firebase endpoint and records what the page sent. */
async function stubCloud(page: Page, options: { failAi?: boolean } = {}): Promise<CloudLog> {
    const log: CloudLog = { ai: [], unexpected: [] };
    await page.route(
        (url) => url.hostname !== "localhost",
        async (route: Route) => {
            const url = new URL(route.request().url());
            if (url.hostname === AI_HOST) {
                const body = route.request().postData() ?? "";
                log.ai.push(body);
                if (options.failAi === true) {
                    await route.fulfill({
                        status: 503,
                        contentType: "application/json",
                        body: '{"error":{"message":"down"}}',
                    });
                    return;
                }
                const text = replyFor(body);
                if (url.pathname.endsWith(":streamGenerateContent")) {
                    await route.fulfill({
                        status: 200,
                        contentType: "text/event-stream",
                        body: `data: ${JSON.stringify({ candidates: [{ index: 0, content: { role: "model", parts: [{ text }] } }] })}\r\n\r\n`,
                    });
                } else {
                    await route.fulfill({ status: 200, contentType: "application/json", body: geminiBody(text) });
                }
            } else if (url.hostname === "content-firebaseappcheck.googleapis.com") {
                await route.fulfill({
                    status: 200,
                    contentType: "application/json",
                    body: JSON.stringify({ token: "stub-app-check-token", ttl: "3600s" }),
                });
            } else if (url.hostname === "firebaseinstallations.googleapis.com") {
                await route.fulfill({
                    status: 200,
                    contentType: "application/json",
                    body: JSON.stringify({
                        name: "projects/000000000000/installations/stub",
                        fid: "cStubInstallationId0000",
                        refreshToken: "stub",
                        authToken: { token: "stub", expiresIn: "604800s" },
                    }),
                });
            } else if (url.hostname === "firebaseremoteconfig.googleapis.com") {
                await route.fulfill({
                    status: 200,
                    contentType: "application/json",
                    body: JSON.stringify({ state: "NO_TEMPLATE" }),
                });
            } else {
                log.unexpected.push(url.href);
                await route.abort();
            }
        },
    );
    return log;
}

const CAPTION_PHRASES = ["दाल तड़का", "chickpeas", "saffron"];

test.describe("Balanced, with no on-device model", () => {
    test("a Hindi caption flies, and Flights shows exactly what was sent", async ({ page }) => {
        const problems = failOnPageErrors(page);
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText(/An easy way to make dal tadka/)).toBeVisible();
        await expect(page.getByRole("button", { name: "Gemini, in the cloud" })).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
        expect(cloud.ai[0]).toContain("दाल तड़का");

        await goTo(page, "Privacy");
        const flights = page.getByRole("heading", { name: "Flights" }).locator("..");
        await expect(flights.getByText("Translating a caption")).toBeVisible();
        await expect(flights.getByText("Captions sent this week")).toBeVisible();
        await flights.getByText(/See exactly what was sent/).click();
        await expect(flights.locator("pre")).toContainText("दाल तड़का");
        await expectAccessible(page);
        expect(problems).toEqual([]);
        expect(cloud.unexpected).toEqual([]);
    });

    test("the exported ledger matches what was sent", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText(/An easy way to make dal tadka/)).toBeVisible();
        await goTo(page, "Privacy");
        const downloading = page.waitForEvent("download");
        await page.getByRole("button", { name: "Export as JSON" }).click();
        const download = await downloading;
        const chunks: Buffer[] = [];
        for await (const chunk of await download.createReadStream()) chunks.push(chunk as Buffer);
        const exported = JSON.parse(Buffer.concat(chunks).toString("utf8")) as {
            totals: { historyBytes: number; captionsThisWeek: number };
            flights: { requests: { payload: string }[] }[];
        };
        expect(exported.totals.historyBytes).toBe(0);
        expect(exported.totals.captionsThisWeek).toBe(1);
        expect(exported.flights[0]?.requests[0]?.payload).toBe(cloud.ai[0]);
    });

    test("a health reel is never sent", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-41");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText("This reel stays on this device")).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("a money reel is never sent", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-43");
        await page.getByRole("button", { name: "Translate from Spanish" }).click();
        await expect(page.getByText("This reel stays on this device")).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("a search never leaves the device", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await askMunin(page, "What was that dal recipe?");
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("दाल तड़का");
        await expect(page.getByRole("button", { name: "Built-in rules, on this device" })).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("the Mirror never leaves the device", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await goTo(page, "Mirror");
        await expect(page.getByText(/This week you watched/)).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("a suggested question about a card goes to the cloud chat model", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-08");
        await page.getByRole("button", { name: "Make it vegetarian" }).click();
        await expect(page.getByText("Swap the paneer for firm tofu.")).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
    });

    test("a typed question about a card stays here in Balanced", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-08");
        await page
            .getByRole("textbox", { name: "Your question about this card" })
            .fill("Can I freeze this for my trip?");
        await page.getByRole("button", { name: "Ask", exact: true }).click();
        await expect(page.getByText("No AI engine can answer this right now.")).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("reading the reels sends only what may go", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.getByRole("button", { name: /Read \d+ reels/ }).click();
        await expect(page.getByRole("button", { name: "Stop" })).toBeVisible();
        await expect(page.getByRole("button", { name: "Stop" })).toHaveCount(0, { timeout: 45_000 });
        expect(cloud.ai.length).toBeGreaterThan(0);
        for (const body of cloud.ai) {
            expect(body).not.toContain("blood pressure");
            expect(body).not.toContain("मधुमेह");
            expect(body).not.toContain("EMI");
            expect(body).not.toContain("hipoteca");
        }
        await page.goto("./#/cards/sample-02");
        await expect(page.getByText("Crispy garlic chickpeas, roasted in the cloud.")).toBeVisible();
    });

    test("when the cloud fails, the rules answer and the attempt is on the record", async ({ page }) => {
        const cloud = await stubCloud(page, { failAi: true });
        await startApp(page);
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText("No AI engine can translate this right now.")).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
        await goTo(page, "Privacy");
        await expect(page.getByText("Translating a caption")).toBeVisible();
    });

    test("reading stops when the cloud keeps failing", async ({ page }) => {
        const cloud = await stubCloud(page, { failAi: true });
        await startApp(page);
        await page.getByRole("button", { name: /Read \d+ reels/ }).click();
        await expect(page.getByText("Munin stopped reading because no AI engine is answering.")).toBeVisible({
            timeout: 45_000,
        });
        expect(cloud.ai.length).toBeLessThanOrEqual(6);
    });
});

test("nothing is requested before the person has chosen a mode", async ({ page }) => {
    await stubCloud(page);
    const requests: string[] = [];
    page.on("request", (request) => {
        if (!request.url().startsWith("http://localhost")) requests.push(request.url());
    });
    await page.goto("./");
    await expect(page.getByRole("button", { name: "Start with the sample reels" })).toBeVisible();
    await page.waitForLoadState("networkidle");
    expect(requests).toEqual([]);
});

test.describe("Sealed", () => {
    test("sends nothing to anyone, even with a project configured", async ({ page }) => {
        const cloud = await stubCloud(page);
        const requests: string[] = [];
        page.on("request", (request) => {
            if (!request.url().startsWith("http://localhost")) requests.push(request.url());
        });
        await startApp(page, "Sealed");
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText("No AI engine can translate this right now.")).toBeVisible();
        await goTo(page, "Mirror");
        await expect(page.getByText(/This week you watched/)).toBeVisible();
        await goTo(page, "Privacy");
        await expect(page.getByText("Cloud: off in Sealed mode").first()).toBeVisible();
        expect(requests).toEqual([]);
        expect(cloud.ai).toEqual([]);
    });

    test("switching to Sealed cuts the cloud at once", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText(/An easy way to make dal tadka/)).toBeVisible();
        expect(cloud.ai).toHaveLength(1);

        await goTo(page, "Privacy");
        await page.getByRole("radio", { name: /^Sealed/ }).check();
        await expect(page.getByText("Cloud: off in Sealed mode").first()).toBeVisible();
        await page.goto("./#/cards/sample-03");
        await page.getByRole("button", { name: "Translate from Spanish" }).click();
        await expect(page.getByText("No AI engine can translate this right now.")).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
    });

    test("Sealed in one tab stops another tab from sending", async ({ page, context }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        const other = await context.newPage();
        const otherCloud = await stubCloud(other);
        await other.goto("./#/cards/sample-01");
        await expect(other.getByRole("button", { name: "Translate from Hindi" })).toBeVisible();

        await goTo(page, "Privacy");
        await page.getByRole("radio", { name: /^Sealed/ }).check();
        await expect(other.locator(".perch")).toHaveAttribute("data-state", "sealed");
        await other.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(other.getByText("No AI engine can translate this right now.")).toBeVisible();
        expect(cloud.ai).toEqual([]);
        expect(otherCloud.ai).toEqual([]);
    });

    test("the chosen mode survives a reload", async ({ page }) => {
        await stubCloud(page);
        await startApp(page, "Sealed");
        await page.reload();
        await goTo(page, "Privacy");
        await expect(page.getByRole("radio", { name: /^Sealed/ })).toBeChecked();
    });
});

test.describe("Boost, with no on-device model", () => {
    test("a search sends only the typed words", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page, "Boost");
        await askMunin(page, "What was that dal recipe?");
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("दाल तड़का");
        expect(cloud.ai).toHaveLength(1);
        expect(cloud.ai[0]).toContain("What was that dal recipe?");
        for (const phrase of CAPTION_PHRASES) expect(cloud.ai[0]).not.toContain(phrase);
    });

    test("the Ask page says the typed words may leave", async ({ page }) => {
        await stubCloud(page);
        await startApp(page, "Boost");
        await goTo(page, "Ask");
        await expect(page.getByText("the words you type may go to Gemini")).toBeVisible();
    });

    test("the Mirror sends totals and nothing else", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page, "Boost");
        await goTo(page, "Mirror");
        await expect(page.getByText("A week of recipes, from totals alone.")).toBeVisible();
        expect(cloud.ai.length).toBe(2);
        for (const body of cloud.ai) {
            expect(body).toContain("reels:");
            expect(body).not.toContain("@");
            for (const phrase of CAPTION_PHRASES) expect(body).not.toContain(phrase);
        }
        await goTo(page, "Privacy");
        await expect(page.getByText("Reduced requests (Boost)")).toBeVisible();
        const history = page.locator(".stats > div", { hasText: "Of your searches and viewing data sent" });
        await expect(history).toContainText("0 B");
    });

    test("a typed card question asks first, and can be kept here", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page, "Boost");
        await page.goto("./#/cards/sample-08");
        await page.getByRole("textbox", { name: "Your question about this card" }).fill("Can I use less oil?");
        await page.getByRole("button", { name: "Ask", exact: true }).click();
        await expect(page.getByText("Your question will be sent to Gemini")).toBeVisible();
        await page.getByRole("button", { name: "Keep it here" }).click();
        expect(cloud.ai).toEqual([]);

        await page.getByRole("button", { name: "Ask", exact: true }).click();
        await page.getByRole("button", { name: "Send it" }).click();
        await expect(page.getByText("Swap the paneer for firm tofu.")).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
        expect(cloud.ai[0]).toContain("Can I use less oil?");
    });

    test("a health question stays on the device even in Boost", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page, "Boost");
        await askMunin(page, "blood pressure medication");
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("A year after my diagnosis");
        expect(cloud.ai).toEqual([]);
    });
});

test.describe("Balanced, with an on-device model", () => {
    test.beforeEach(async ({ page }) => {
        await installFakeOnDeviceModel(page);
    });

    test("an English caption runs on the device and doesn't fly", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-02");
        await page.getByRole("button", { name: "Read with AI" }).click();
        await expect(page.getByText("Crispy garlic chickpeas, roasted on this device.")).toBeVisible();
        await expect(page.getByRole("button", { name: "Gemini Nano, on this device" }).first()).toBeVisible();
        expect(cloud.ai).toEqual([]);
    });

    test("a translation still goes to the cloud first", async ({ page }) => {
        const cloud = await stubCloud(page);
        await startApp(page);
        await page.goto("./#/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText(/An easy way to make dal tadka/)).toBeVisible();
        expect(cloud.ai).toHaveLength(1);
    });
});

test("a request cut off by closing the tab is still on the record", async ({ page, context }) => {
    await stubCloud(page);
    await page.route(`https://${AI_HOST}/**`, () => new Promise(() => undefined));
    await startApp(page);
    await page.goto("./#/cards/sample-01");
    await page.getByRole("button", { name: "Translate from Hindi" }).click();
    await expect(page.locator(".perch")).toHaveAttribute("data-state", "flying");
    await page.close();

    const next = await context.newPage();
    await stubCloud(next);
    await next.goto("./#/privacy");
    await expect(next.getByText("Translating a caption")).toBeVisible();
    await expect(next.getByText(/No reply on record/)).toBeVisible();
});

test("clearing the list doesn't claim nothing was ever sent", async ({ page }) => {
    await stubCloud(page);
    await startApp(page);
    await page.goto("./#/cards/sample-01");
    await page.getByRole("button", { name: "Translate from Hindi" }).click();
    await expect(page.getByText(/An easy way to make dal tadka/)).toBeVisible();
    await goTo(page, "Privacy");
    await page.getByRole("button", { name: "Clear this list" }).click();
    await expect(page.getByText(/No flights since you cleared this list/)).toBeVisible();
    await expect(page.getByText("No AI request has left this device")).toHaveCount(0);
});

test("the raven takes off while a request is in the air", async ({ page }) => {
    const cloud: string[] = [];
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => {
        release = resolve;
    });
    await stubCloud(page);
    await page.route(`https://${AI_HOST}/**`, async (route) => {
        cloud.push(route.request().postData() ?? "");
        await held;
        await route.fulfill({
            status: 200,
            contentType: "application/json",
            body: geminiBody(
                JSON.stringify({
                    sourceLanguage: "hi",
                    englishText: `Done: ${DAL_TRANSLATION}`,
                    notes: null,
                }),
            ),
        });
    });
    await startApp(page);
    await page.goto("./#/cards/sample-01");
    const perch = page.locator(".perch");
    await expect(perch).not.toHaveAttribute("data-state", "flying");
    await page.getByRole("button", { name: "Translate from Hindi" }).click();
    await expect(perch).toHaveAttribute("data-state", "flying");
    await expect(perch).toContainText("Sending to Gemini");
    release();
    await expect(page.getByText(/^Done:/)).toBeVisible();
    await expect(perch).not.toHaveAttribute("data-state", "flying", { timeout: 5000 });
    await expect(perch).toContainText("1 flight");
});
