import AxeBuilder from "@axe-core/playwright";
import { expect, type Page, type Request } from "@playwright/test";

/** Every request the page makes to anywhere but its own origin. */
export function watchExternalRequests(page: Page, baseURL: string): Request[] {
    const origin = new URL(baseURL).origin;
    const external: Request[] = [];
    page.on("request", (request) => {
        const url = new URL(request.url());
        if ((url.protocol === "http:" || url.protocol === "https:") && url.origin !== origin) external.push(request);
    });
    return external;
}

/** Fails a test on any uncaught page error or Content-Security-Policy violation. */
export function failOnPageErrors(page: Page): string[] {
    const problems: string[] = [];
    page.on("pageerror", (error) => problems.push(`page error: ${error.message}`));
    page.on("console", (message) => {
        if (message.type() === "error" && /Content Security Policy|Refused to/i.test(message.text())) {
            problems.push(`CSP: ${message.text()}`);
        }
    });
    return problems;
}

/** Goes through first run in the given mode and lands on Home with the sample reels. */
export async function startApp(page: Page, mode: "Sealed" | "Balanced" | "Boost" = "Balanced"): Promise<void> {
    await page.goto("./");
    await page.getByRole("radio", { name: new RegExp(`^${mode}`) }).check();
    await page.getByRole("button", { name: "Start with the sample reels" }).click();
    await expect(page.getByRole("heading", { name: "Recently watched" })).toBeVisible();
}

/** Moves within the app the way a person does, without a page load, so in-memory state is kept. */
export async function goTo(
    page: Page,
    label: "Home" | "Ask" | "Cards" | "Mirror" | "Challenge" | "Privacy",
): Promise<void> {
    await page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: label, exact: true }).click();
}

/** Asks a question on the Ask screen. */
export async function askMunin(page: Page, question: string): Promise<void> {
    await goTo(page, "Ask");
    await page.getByRole("searchbox", { name: "Your question" }).fill(question);
    await page.keyboard.press("Enter");
}

/**
 * Runs an accessibility audit and fails on any serious or critical violation. Waits for running transitions first: a
 * pill that was just selected fades its background in, and a contrast check taken half-way through measures a colour
 * nobody sees once it settles. Looping animations, like the raven's perch, never finish, so only transitions count.
 */
export async function expectAccessible(page: Page): Promise<void> {
    await page.evaluate(() =>
        Promise.all(
            document
                .getAnimations()
                .filter((animation) => animation instanceof CSSTransition)
                .map((animation) => animation.finished.catch(() => undefined)),
        ),
    );
    const { violations } = await new AxeBuilder({ page }).analyze();
    const serious = violations.filter((violation) => violation.impact === "serious" || violation.impact === "critical");
    expect(
        serious.map(
            (violation) => `${violation.id}: ${violation.nodes.map((node) => node.target.join(" ")).join(", ")}`,
        ),
    ).toEqual([]);
}

/** A browser without Chrome's built-in model but with a GPU: the case the Gemma bridge is for. */
export async function useBrowserWithoutBuiltInModel(page: Page): Promise<void> {
    await page.addInitScript(() => {
        delete (window as unknown as { LanguageModel?: unknown }).LanguageModel;
        Object.defineProperty(navigator, "gpu", {
            value: { requestAdapter: () => Promise.resolve({}) },
            configurable: true,
        });
    });
}

/**
 * A stand-in for Chrome's built-in model, installed before the page's scripts run. It answers by the task its system
 * prompt describes, and counts what it was asked.
 */
export async function installFakeOnDeviceModel(page: Page): Promise<void> {
    await page.addInitScript(() => {
        const answer = (system: string): string => {
            if (system.includes("search plan")) {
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
            if (system.includes("using only the numbered memories")) return "Use one cup of toor dal [1].";
            if (system.includes("summarize a short video")) {
                return JSON.stringify({
                    summary: "Crispy garlic chickpeas, roasted on this device.",
                    topics: ["cooking"],
                });
            }
            if (system.includes("saved knowledge card")) return "An answer from this device.";
            if (system.includes("knowledge card")) {
                return JSON.stringify({
                    kind: "GENERIC",
                    title: "not grounded at all",
                    ingredients: [],
                    steps: [],
                    items: [],
                    places: [],
                    confidence: 0.5,
                });
            }
            if (system.includes("screen text")) return JSON.stringify({ category: "NONE", confidence: 0.9 });
            if (system.includes("viewing week")) return "A calm week, written on this device.";
            if (system.includes("changed in a person")) return "A little more than last week, written on this device.";
            return "An answer from this device.";
        };
        const textOf = (prompts: readonly { content: readonly { value: unknown }[] }[] | undefined): string =>
            (prompts ?? []).flatMap((prompt) => prompt.content.map((part) => String(part.value))).join(" ");
        const scope = window as unknown as { LanguageModel: unknown; __onDevicePrompts: number };
        scope.__onDevicePrompts = 0;
        scope.LanguageModel = {
            availability: () => Promise.resolve("available"),
            create: (options: { initialPrompts?: readonly { content: readonly { value: unknown }[] }[] }) => {
                const reply = answer(textOf(options.initialPrompts));
                return Promise.resolve({
                    prompt: () => {
                        scope.__onDevicePrompts++;
                        return Promise.resolve(reply);
                    },
                    promptStreaming: () => {
                        scope.__onDevicePrompts++;
                        return new ReadableStream<string>({
                            start(controller) {
                                for (const word of reply.split(/(?<= )/)) controller.enqueue(word);
                                controller.close();
                            },
                        });
                    },
                    measureInputUsage: () => Promise.resolve(1),
                    destroy: () => undefined,
                });
            },
        };
    });
}
