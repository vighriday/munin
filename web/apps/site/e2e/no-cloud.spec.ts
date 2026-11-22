// The site as a judge opens it before any Firebase project exists: no cloud, no on-device model. Everything must work
// with the built-in rules, say so, and make no request to anywhere but its own origin.

import { expect, test } from "@playwright/test";
import {
    expectAccessible,
    failOnPageErrors,
    goTo,
    installFakeOnDeviceModel,
    startApp,
    useBrowserWithoutBuiltInModel,
    watchExternalRequests,
} from "./helpers.ts";

test.describe("with no cloud and no model", () => {
    test("first run explains the modes and starts on Balanced", async ({ page }) => {
        await page.goto("/");
        await expect(page.getByRole("heading", { name: "Your scroll, remembered." })).toBeVisible();
        await expect(page.getByRole("radio", { name: /^Balanced/ })).toBeChecked();
        await expect(page.getByText("This build has no cloud connected")).toBeVisible();
        await expectAccessible(page);
    });

    test("every screen works on the rules and nothing leaves", async ({ page, baseURL }) => {
        const external = watchExternalRequests(page, baseURL ?? "");
        const problems = failOnPageErrors(page);
        await startApp(page);
        await expect(page.getByText("43 reels in this browser, encrypted.")).toBeVisible();
        await expectAccessible(page);

        await page.getByRole("searchbox", { name: /Ask Munin/ }).fill("What was that dal recipe?");
        await page.getByRole("button", { name: "Ask", exact: true }).click();
        await expect(page.getByRole("heading", { name: "Ask Munin" })).toBeVisible();
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("दाल तड़का");
        await expect(page.getByRole("button", { name: "Built-in rules, on this device" })).toBeVisible();
        await expectAccessible(page);

        await page
            .getByRole("link", { name: /दाल तड़का/ })
            .first()
            .click();
        await expect(page.getByRole("heading", { name: "Ingredients" })).toBeVisible();
        await expect(page.getByText("1 कप अरहर दाल", { exact: true })).toBeVisible();
        await expectAccessible(page);

        await goTo(page, "Cards");
        await expect(page.getByRole("heading", { name: "Cards", exact: true })).toBeVisible();
        await page.getByRole("link", { name: /^Place \d+/ }).click();
        await expect(page.getByRole("link", { name: /Lantern Alley|momo stall/i })).toBeVisible();
        await expectAccessible(page);

        await goTo(page, "Mirror");
        await expect(page.getByText(/This week you watched \d+ reels/)).toBeVisible();
        await expect(page.getByRole("heading", { name: "What changed" })).toBeVisible();
        await expectAccessible(page);

        await goTo(page, "Challenge");
        await expect(page.getByRole("group", { name: "Answers" })).toBeVisible();
        await expectAccessible(page);

        await goTo(page, "Privacy");
        await expect(page.getByText("Cloud: not configured in this build").first()).toBeVisible();
        await expect(page.getByText("No flights yet. No AI request has left this device.")).toBeVisible();
        await expectAccessible(page);

        expect(external.map((request) => request.url())).toEqual([]);
        expect(problems).toEqual([]);
    });

    test("the memory survives a reload", async ({ page }) => {
        await startApp(page);
        await page.reload();
        await expect(page.getByRole("heading", { name: "Recently watched" })).toBeVisible();
    });

    test("the stored memory is ciphertext", async ({ page }) => {
        await startApp(page);
        const stored = await page.evaluate(
            () =>
                new Promise<{ text: string; extractable: boolean }>((resolve, reject) => {
                    const open = indexedDB.open("munin-memory");
                    open.onerror = () => {
                        reject(new Error("open failed"));
                    };
                    open.onsuccess = () => {
                        const db = open.result;
                        const transaction = db.transaction(["reels", "vault"]);
                        const reels = transaction.objectStore("reels").getAll();
                        const vault = transaction.objectStore("vault").get("main");
                        transaction.oncomplete = () => {
                            const records = reels.result as { data: ArrayBuffer }[];
                            const text = records.map((record) => new TextDecoder().decode(record.data)).join("");
                            const { key } = vault.result as { key: CryptoKey };
                            resolve({ text, extractable: key.extractable });
                        };
                    };
                }),
        );
        expect(stored.text).not.toContain("saffron");
        expect(stored.text).not.toContain("chickpeas");
        expect(stored.extractable).toBe(false);
    });

    test("sensitive reels stay off the lists until asked for", async ({ page }) => {
        await startApp(page);
        await goTo(page, "Cards");
        await expect(page.getByRole("link", { name: /A year after my diagnosis/ })).toHaveCount(0);
        await page.getByRole("button", { name: "Show them" }).click();
        await expect(page.getByRole("link", { name: /A year after my diagnosis/ })).toBeVisible();
    });

    test("a card about a sensitive topic says it stays here", async ({ page }) => {
        await startApp(page);
        await page.goto("/cards/sample-40");
        await expect(page.getByText("every AI task on it stays on this device")).toBeVisible();
    });

    test("a question about a child is refused", async ({ page }) => {
        await startApp(page);
        await page.goto(`/ask?q=${encodeURIComponent("what helps my daughter sleep")}`);
        await expect(page.getByRole("region", { name: "Answer" })).toContainText(
            "doesn't process anything about children",
        );
    });

    test("an empty search result is explained", async ({ page }) => {
        await startApp(page);
        await page.goto(`/ask?q=${encodeURIComponent("quantum chromodynamics")}`);
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("Nothing in your memory matches");
        await expect(page.getByRole("link", { name: "browse your cards" })).toBeVisible();
    });

    test("translation says plainly that no engine is available", async ({ page }) => {
        await startApp(page);
        await page.goto("/cards/sample-01");
        await page.getByRole("button", { name: "Translate from Hindi" }).click();
        await expect(page.getByText("No AI engine can translate this right now.")).toBeVisible();
    });

    test("a full challenge round reaches a score", async ({ page }) => {
        await startApp(page);
        await goTo(page, "Challenge");
        for (let question = 0; question < 5; question++) {
            await page.getByRole("group", { name: "Answers" }).getByRole("button").first().click();
            await page.getByRole("button", { name: /Next question|See my score/ }).click();
        }
        await expect(page.getByText(/of 5/)).toBeVisible();
        await expect(page.getByRole("button", { name: "Play another round" })).toBeVisible();
    });

    test("an unknown address has a way back", async ({ page }) => {
        await startApp(page);
        await page.goto("/no/such/page");
        await expect(page.getByRole("heading", { name: "There's nothing at this address" })).toBeVisible();
        await page.getByRole("link", { name: "Go to Home" }).click();
        await expect(page.getByRole("heading", { name: "Recently watched" })).toBeVisible();
    });

    test("a deleted card explains itself", async ({ page }) => {
        await startApp(page);
        await page.goto("/cards/not-a-reel");
        await expect(page.getByRole("heading", { name: "This card is gone" })).toBeVisible();
    });

    test("sample reels can be removed and loaded again", async ({ page }) => {
        await startApp(page);
        await goTo(page, "Privacy");
        await page.getByRole("button", { name: "Remove sample reels" }).click();
        await goTo(page, "Home");
        await expect(page.getByRole("heading", { name: "Your memory is empty" })).toBeVisible();
        await page.getByRole("button", { name: "Load sample reels" }).click();
        await expect(page.getByRole("heading", { name: "Recently watched" })).toBeVisible();
    });

    test("erasing everything returns to first run", async ({ page }) => {
        await startApp(page);
        await goTo(page, "Privacy");
        await page.getByRole("button", { name: "Erase everything" }).click();
        await page.getByRole("button", { name: "Erase it all" }).click();
        await expect(page.getByRole("button", { name: "Start with the sample reels" })).toBeVisible();
    });

    test("the app can be used with the keyboard alone", async ({ page }) => {
        await startApp(page);
        await page.keyboard.press("Tab");
        await expect(page.getByRole("link", { name: "Skip to content" })).toBeFocused();
        await page.keyboard.press("Enter");
        await page.getByRole("searchbox", { name: /Ask Munin/ }).focus();
        await page.keyboard.type("core workout");
        await page.keyboard.press("Enter");
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("core");
    });

    test("the Gemma download needs explicit consent", async ({ page }) => {
        await useBrowserWithoutBuiltInModel(page);
        await startApp(page);
        await goTo(page, "Privacy");
        const download = page.getByRole("button", { name: "Download Gemma 4" });
        await expect(download).toBeDisabled();
        await page.getByRole("checkbox", { name: /I agree to download 2.3 GB/ }).check();
        await expect(download).toBeEnabled();
    });

    test("Sealed mode blocks the Gemma download", async ({ page }) => {
        await useBrowserWithoutBuiltInModel(page);
        await startApp(page, "Sealed");
        await goTo(page, "Privacy");
        await expect(page.getByText("Sealed mode blocks downloads.")).toBeVisible();
        await expect(page.getByRole("button", { name: "Download Gemma 4" })).toHaveCount(0);
    });

    test("Chrome's own model can be downloaded from Privacy", async ({ page }) => {
        await page.addInitScript(() => {
            let ready = false;
            (window as unknown as { LanguageModel: unknown }).LanguageModel = {
                availability: () => Promise.resolve(ready ? "available" : "downloadable"),
                create: () => {
                    ready = true;
                    return Promise.resolve({ destroy: () => undefined });
                },
            };
        });
        await startApp(page);
        await goTo(page, "Privacy");
        await page.getByRole("button", { name: "Download with Chrome" }).click();
        await expect(page.getByText("Ready. Munin uses it for on-device AI.")).toBeVisible();
    });

    test("stays usable at phone width with no sideways scroll", async ({ page }) => {
        await page.setViewportSize({ width: 360, height: 720 });
        await startApp(page);
        for (const path of ["/", "/ask?q=dal", "/cards", "/cards/sample-01", "/mirror", "/challenge", "/privacy"]) {
            await page.goto(path);
            await expect(page.getByRole("main")).toBeVisible();
            const overflow = await page.evaluate(
                () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
            );
            expect(overflow, path).toBeLessThanOrEqual(0);
        }
        await expectAccessible(page);
    });
});

test.describe("with an on-device model and no cloud", () => {
    test.beforeEach(async ({ page }) => {
        await installFakeOnDeviceModel(page);
    });

    test("answers on the device, says so, and sends nothing", async ({ page, baseURL }) => {
        const external = watchExternalRequests(page, baseURL ?? "");
        await startApp(page);
        await page.goto(`/ask?q=${encodeURIComponent("What was that dal recipe?")}`);
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("Use one cup of toor dal [1].");
        await expect(page.getByRole("button", { name: "Gemini Nano, on this device" })).toBeVisible();
        expect(
            await page.evaluate(() => (window as unknown as { __onDevicePrompts: number }).__onDevicePrompts),
        ).toBeGreaterThan(0);
        expect(external).toEqual([]);
    });

    test("a chip explains where and why", async ({ page }) => {
        await startApp(page);
        await page.goto(`/ask?q=${encodeURIComponent("What was that dal recipe?")}`);
        await page.getByRole("button", { name: "Gemini Nano, on this device" }).click();
        await expect(page.getByText("Your searches and history stay on this device.")).toBeVisible();
    });

    test("reads a reel on the device and drops what isn't grounded", async ({ page, baseURL }) => {
        const external = watchExternalRequests(page, baseURL ?? "");
        await startApp(page);
        await page.goto("/cards/sample-02");
        await page.getByRole("button", { name: "Read with AI" }).click();
        await expect(page.getByText("Crispy garlic chickpeas, roasted on this device.")).toBeVisible();
        // The model's card had nothing the caption says, so the rules' ingredients stay.
        await expect(page.getByText("1 can chickpeas", { exact: true })).toBeVisible();
        await expect(page.getByText("not grounded at all")).toHaveCount(0);
        expect(external).toEqual([]);
    });

    test("writes the Mirror on the device", async ({ page }) => {
        await startApp(page);
        await goTo(page, "Mirror");
        await expect(page.getByText("A calm week, written on this device.")).toBeVisible();
        await expect(page.getByRole("button", { name: "Gemini Nano, on this device" }).first()).toBeVisible();
    });

    test("Sealed mode keeps working on the device", async ({ page, baseURL }) => {
        const external = watchExternalRequests(page, baseURL ?? "");
        await startApp(page, "Sealed");
        await page.goto(`/ask?q=${encodeURIComponent("What was that dal recipe?")}`);
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("Use one cup of toor dal [1].");
        expect(external).toEqual([]);
    });
});

test.describe("offline", () => {
    test.use({ serviceWorkers: "allow" });

    test("opens with no network once it has been loaded, and says it's offline", async ({ page, context }) => {
        await startApp(page);
        await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
        await page.waitForFunction(() => navigator.serviceWorker.controller !== null);
        await context.setOffline(true);
        await page.reload();
        await expect(page.getByRole("heading", { name: "Recently watched" })).toBeVisible();
        await expect(page.getByText("You're offline.")).toBeVisible();
        await page.getByRole("searchbox", { name: /Ask Munin/ }).fill("core workout");
        await page.keyboard.press("Enter");
        await expect(page.getByRole("region", { name: "Answer" })).toContainText("core");
        await context.setOffline(false);
    });
});
