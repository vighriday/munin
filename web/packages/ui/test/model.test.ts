// The app's behaviour end to end, below the screens: the real Firebase SDK, router, inference service and encrypted
// store, with only `LanguageModel`, the network and IndexedDB replaced.

import { readFileSync } from "node:fs";
import { deleteApp, getApps } from "firebase/app";
import { IDBFactory } from "fake-indexeddb";
import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { MuninAi, type LanguageModelProvider } from "@munin/ai";
import { MemoryStore, type SampleFile } from "@munin/memory";
import { PrivacyMode, Route } from "@munin/router";
import { AppModel, catchUpOrder, parseScreen, setAppBase, suggestedQuestions, type AppChannel } from "../src/index.ts";

const SAMPLE = JSON.parse(
    readFileSync(new URL("../../../../shared/sample-memory.json", import.meta.url), "utf8"),
) as SampleFile;

const CLOUD_ENV = {
    VITE_FIREBASE_API_KEY: "test-key",
    VITE_FIREBASE_APP_ID: "1:1:web:1",
    VITE_FIREBASE_PROJECT_ID: "test-project",
    VITE_FIREBASE_APPCHECK_DEBUG_TOKEN: "test-token",
};

const PLAN = JSON.stringify({
    keywords: ["dal"],
    expansions: [],
    creators: [],
    topics: [],
    kinds: [],
    timeWindow: "ANY",
    language: "en",
});

function geminiResponse(text: string): Response {
    return new Response(
        JSON.stringify({
            candidates: [{ index: 0, finishReason: "STOP", content: { role: "model", parts: [{ text }] } }],
        }),
        { status: 200, headers: { "Content-Type": "application/json" } },
    );
}

function geminiStream(text: string): Response {
    const chunk = JSON.stringify({ candidates: [{ index: 0, content: { role: "model", parts: [{ text }] } }] });
    return new Response(`data: ${chunk}\r\n\r\n`, { status: 200, headers: { "Content-Type": "text/event-stream" } });
}

/** A reply chosen by what the request asks for, as the cloud or a model on the device would give. */
function replyFor(request: string): string {
    if (request.includes("search plan")) return PLAN;
    if (request.includes("using only the numbered memories")) return "Use toor dal [1].";
    if (request.includes("translate a short video")) {
        return JSON.stringify({
            sourceLanguage: "hi",
            englishText: request.includes("मधुमेह")
                ? "Breakfast with diabetes. After your morning medication, have moong dal pancakes, sprout salad or porridge. Avoid sweet fruit and white bread, and ask your doctor for advice."
                : "Easy dal tadka\nIngredients: 1 cup dal, 2 tomatoes, 1 spoon cumin, 4 garlic cloves, 2 spoons ghee, salt.\nMethod:\n1. Cook the dal with turmeric and salt for 3 whistles.\n2. Fry cumin and garlic in ghee until golden.\n3. Add the tomatoes, soften them and mix the tempering into the dal.",
            notes: null,
        });
    }
    if (request.includes("summarize a short video")) {
        return JSON.stringify({ summary: "Crispy garlic chickpeas, roasted dry.", topics: ["cooking"] });
    }
    if (request.includes("into a knowledge card")) {
        return JSON.stringify({
            kind: "RECIPE",
            title: "Crispy garlic chickpeas",
            ingredients: ["1 can chickpeas", "2 cups of invented cream"],
            steps: ["Pat the chickpeas completely dry"],
            items: [],
            places: [],
            confidence: 0.9,
        });
    }
    if (request.includes("multiple-choice")) {
        return JSON.stringify({ question: "Which one?", options: ["w", "x", "y", "z"], answerIndex: 0 });
    }
    if (request.includes("viewing week")) return "A model's week.";
    if (request.includes("changed in a person")) return "A model's comparison.";
    if (request.includes("screen text")) return JSON.stringify({ category: "NONE", confidence: 0.9 });
    return "A model's answer.";
}

function installOnDeviceModel(): { prompts: string[] } {
    const log = { prompts: [] as string[] };
    const provider: LanguageModelProvider = {
        availability: () => Promise.resolve("available"),
        create: (options = {}) => {
            const system = JSON.stringify(options.initialPrompts ?? []);
            return Promise.resolve({
                prompt: (input) => {
                    log.prompts.push(JSON.stringify(input));
                    return Promise.resolve(replyFor(`${system}\n${JSON.stringify(input)}`));
                },
                promptStreaming: (input) => {
                    log.prompts.push(JSON.stringify(input));
                    return new ReadableStream<string>({
                        start(controller) {
                            controller.enqueue(replyFor(`${system}\n${JSON.stringify(input)}`));
                            controller.close();
                        },
                    });
                },
                measureInputUsage: () => Promise.resolve(1),
                destroy: () => undefined,
            });
        },
    };
    (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = provider;
    return log;
}

let network: ReturnType<typeof vi.fn<typeof fetch>>;
let opened: MemoryStore[] = [];

function sentBodies(): string[] {
    return network.mock.calls.map(([, init]) => init?.body as string);
}

beforeEach(() => {
    opened = [];
    network = vi.fn<typeof fetch>((url, init) => {
        const request = (init?.body as string | undefined) ?? "";
        const text = replyFor(request);
        return Promise.resolve(
            (url as string).includes("streamGenerateContent") ? geminiStream(text) : geminiResponse(text),
        );
    });
    vi.stubGlobal("fetch", network);
    vi.stubGlobal("window", globalThis);
    vi.stubGlobal("navigator", { onLine: true });
});

afterEach(async () => {
    for (const store of opened) store.close();
    delete (globalThis as { LanguageModel?: unknown }).LanguageModel;
    vi.unstubAllGlobals();
    await Promise.all(getApps().map((app) => deleteApp(app)));
});

async function appWith(
    options: {
        env?: Record<string, unknown>;
        mode?: PrivacyMode;
        factory?: IDBFactory;
        onboard?: boolean;
        channel?: AppChannel;
        reload?: () => void;
        beforeErase?: () => Promise<void>;
    } = {},
): Promise<AppModel> {
    const store = await MemoryStore.open({ indexedDB: options.factory ?? new IDBFactory(), name: "test" });
    opened.push(store);
    const values = new Map<string, string>();
    const record: { model: AppModel | null } = { model: null };
    const ai = new MuninAi({
        env: options.env ?? CLOUD_ENV,
        scope: globalThis,
        mode: AppModel.savedMode(store),
        budgetStore: {
            getItem: (key) => values.get(key) ?? null,
            setItem: (key, value) => {
                values.set(key, value);
            },
        },
        onEvent: (event) => record.model?.record(event),
        cloudStartup: {
            activateAppCheck: () => Promise.resolve(),
            fetchRemoteValues: () => Promise.reject(new Error("offline in tests")),
        },
    });
    const model = new AppModel({
        ai,
        store,
        loadSample: () => Promise.resolve(SAMPLE),
        ...(options.channel === undefined ? {} : { channel: options.channel }),
        ...(options.reload === undefined ? {} : { reload: options.reload }),
        ...(options.beforeErase === undefined ? {} : { beforeErase: options.beforeErase }),
    });
    record.model = model;
    await ai.start();
    if (options.onboard !== false) await model.completeFirstRun(options.mode ?? PrivacyMode.BALANCED);
    return model;
}

const SENSITIVE_PHRASES = ["blood pressure", "मधुमेह", "EMI", "hipoteca"];

describe("first run", () => {
    test("starts un-onboarded and stores the chosen mode with the sample", async () => {
        const model = await appWith({ onboard: false });
        expect(model.onboarded).toBe(false);
        await model.completeFirstRun(PrivacyMode.SEALED);
        expect(model.onboarded).toBe(true);
        expect(model.reels).toHaveLength(SAMPLE.reels.length);
        expect(model.status.mode).toBe(PrivacyMode.SEALED);
    });

    test("nothing can leave before the person has chosen a mode", async () => {
        const model = await appWith({ onboard: false });
        expect(model.status.mode).toBe(PrivacyMode.SEALED);
        await fetch("https://example.test/").catch(() => undefined);
        expect(network).not.toHaveBeenCalled();
    });

    test("the mode and memory survive a new session", async () => {
        const factory = new IDBFactory();
        const first = await appWith({ factory, mode: PrivacyMode.BOOST });
        first.store.close();
        const second = await appWith({ factory, onboard: false });
        expect(second.onboarded).toBe(true);
        expect(second.status.mode).toBe(PrivacyMode.BOOST);
        expect(second.reels).toHaveLength(SAMPLE.reels.length);
    });

    test("general lists leave out the sensitive reels", async () => {
        const model = await appWith();
        expect(model.sensitiveReels.map((reel) => reel.id)).toEqual(
            expect.arrayContaining(["sample-40", "sample-41", "sample-42", "sample-43"]),
        );
        expect(model.openReels).toHaveLength(SAMPLE.reels.length - 4);
    });
});

describe("Ask Munin", () => {
    test("with no engine, the rules answer and nothing is sent", async () => {
        const model = await appWith();
        const result = await model.ask("What was that dal recipe?", () => undefined);
        expect(result.status).toBe("answered");
        expect(result.hits[0]?.reel.id).toBe("sample-01");
        expect(result.answer.provenance.engine).toBe("RULES");
        expect(network).not.toHaveBeenCalled();
    });

    test("with an on-device engine, it streams an answer and sends nothing", async () => {
        const device = installOnDeviceModel();
        const model = await appWith();
        const seen: string[] = [];
        const result = await model.ask("What was that dal recipe?", (text) => seen.push(text));
        expect(result.answer.value).toBe("Use toor dal [1].");
        expect(result.answer.provenance.engine).toBe("NANO");
        expect(seen.at(-1)).toBe("Use toor dal [1].");
        expect(device.prompts.length).toBe(2);
        expect(network).not.toHaveBeenCalled();
    });

    test("in Boost with no engine, only the typed words go out", async () => {
        const model = await appWith({ mode: PrivacyMode.BOOST });
        const result = await model.ask("What was that dal recipe?", () => undefined);
        expect(result.hits[0]?.reel.id).toBe("sample-01");
        expect(network).toHaveBeenCalledTimes(1);
        const [body] = sentBodies();
        expect(body).toContain("What was that dal recipe?");
        expect(body).not.toContain("दाल");
        expect(body).not.toContain("@saffron");
    });

    test("a question about a child is refused and never run", async () => {
        const device = installOnDeviceModel();
        const model = await appWith();
        const result = await model.ask("what helps my daughter sleep", () => undefined);
        expect(result.status).toBe("refused");
        expect(result.hits).toEqual([]);
        expect(device.prompts).toEqual([]);
        expect(network).not.toHaveBeenCalled();
    });

    test("a question with no match says so without running the answer task", async () => {
        const device = installOnDeviceModel();
        const model = await appWith();
        const result = await model.ask("quantum chromodynamics", () => undefined);
        expect(result.status).toBe("no-match");
        expect(result.answer.value).toContain("Nothing in your memory");
        // Only the plan ran.
        expect(device.prompts).toHaveLength(1);
    });

    test("an answer citing a source it wasn't given is replaced by the plain matches", async () => {
        const provider = installOnDeviceModel();
        const base = (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel!;
        (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = {
            ...base,
            create: async (options = {}) => {
                const session = await base.create(options);
                const isAnswer = JSON.stringify(options.initialPrompts ?? []).includes("numbered memories");
                if (!isAnswer) return session;
                return {
                    ...session,
                    promptStreaming: () =>
                        new ReadableStream<string>({
                            start(controller) {
                                controller.enqueue("It was in [9].");
                                controller.close();
                            },
                        }),
                };
            },
        };
        const model = await appWith();
        const result = await model.ask("What was that dal recipe?", () => undefined);
        expect(result.answer.value).toContain("Found");
        expect(result.answer.provenance.engine).toBe("RULES");
        expect(provider.prompts.length).toBeGreaterThan(0);
    });

    test("a model can't add a search term the person didn't use", async () => {
        installOnDeviceModel();
        const model = await appWith();
        const result = await model.ask("quantum chromodynamics", () => undefined);
        expect(result.plan.keywords).not.toContain("dal");
        expect(result.hits).toEqual([]);
    });

    test("a health question never goes out, even in Boost", async () => {
        const model = await appWith({ mode: PrivacyMode.BOOST });
        const result = await model.ask("blood pressure medication", () => undefined);
        expect(result.hits[0]?.reel.id).toBe("sample-40");
        expect(network).not.toHaveBeenCalled();
    });
});

describe("reading reels", () => {
    test("keeps a model's grounded values and drops the invented ones", async () => {
        installOnDeviceModel();
        const model = await appWith();
        expect(await model.readReel("sample-02")).toBe(true);
        const reel = model.store.reel("sample-02");
        expect(reel?.ai.summary?.value.summary).toBe("Crispy garlic chickpeas, roasted dry.");
        const ingredients = reel?.ai.card?.value.fields.ingredients.map((value) => value.text);
        expect(ingredients).toEqual(["1 can chickpeas"]);
        expect(reel?.ai.card?.provenance.engine).toBe("NANO");
        expect(reel?.ai.readAt).toBeDefined();
    });

    test("with no engine, a reel stays unread and on the rules", async () => {
        const model = await appWith({ env: {} });
        expect(await model.readReel("sample-02")).toBe(false);
        expect(model.store.reel("sample-02")?.ai).toEqual({});
        expect(model.hasEngine).toBe(false);
    });

    test("catching up in the cloud never sends a sensitive reel", async () => {
        const model = await appWith();
        await model.catchUp();
        expect(network).toHaveBeenCalled();
        for (const body of sentBodies()) {
            for (const phrase of SENSITIVE_PHRASES) expect(body).not.toContain(phrase);
        }
        expect(model.catchUpProgress).toBeNull();
    });

    test("with only the cloud, a sensitive reel isn't waiting to be read", async () => {
        const model = await appWith();
        await model.catchUp();
        expect(model.unreadReels).toEqual([]);
        expect(model.store.reel("sample-40")?.ai.readAt).toBeUndefined();
    });

    test("with an on-device engine, sensitive reels are read too, on the device", async () => {
        const device = installOnDeviceModel();
        const model = await appWith({ env: {} });
        expect(model.unreadReels.map((reel) => reel.id)).toContain("sample-40");
        await model.catchUp();
        expect(model.store.reel("sample-40")?.ai.readAt).toBeDefined();
        expect(device.prompts.length).toBeGreaterThan(0);
        expect(network).not.toHaveBeenCalled();
        expect(model.unreadReels).toEqual([]);
    });

    test("stops after three reels in a row with no answer", async () => {
        network.mockImplementation(() => Promise.resolve(new Response("{}", { status: 503 })));
        const model = await appWith();
        await model.catchUp();
        expect(model.error).toContain("stopped reading");
        expect(network.mock.calls.length).toBeLessThanOrEqual(6);
        model.clearError();
        expect(model.error).toBeNull();
    });

    test("can be cancelled", async () => {
        const model = await appWith();
        const running = model.catchUp();
        model.cancelCatchUp();
        await running;
        expect(model.catchUpProgress).toBeNull();
        expect(model.unreadReels.length).toBeGreaterThan(30);
    });
});

describe("translation", () => {
    test("a public caption goes to the cloud and is kept with its provenance", async () => {
        const model = await appWith();
        expect(await model.translate("sample-01")).toBe("translated");
        const translation = model.store.reel("sample-01")?.ai.translation;
        expect(translation?.value.englishText).toContain("Easy dal tadka");
        expect(translation?.provenance.engine).toBe("CLOUD");
        expect(model.events.at(-1)?.sends).toHaveLength(1);
    });

    test("a translation that loses a number isn't kept", async () => {
        network.mockImplementation(() =>
            Promise.resolve(
                geminiResponse(JSON.stringify({ sourceLanguage: "hi", englishText: "Easy dal.", notes: null })),
            ),
        );
        const model = await appWith();
        expect(await model.translate("sample-01")).toBe("unavailable");
        expect(model.store.reel("sample-01")?.ai.translation).toBeUndefined();
    });

    test("a translation that invents a quantity isn't kept", async () => {
        const draft = JSON.parse(replyFor("translate a short video")) as { englishText: string };
        network.mockImplementation(() =>
            Promise.resolve(
                geminiResponse(JSON.stringify({ ...draft, englishText: `${draft.englishText}\nAdd 900 g salt.` })),
            ),
        );
        const model = await appWith();
        expect(await model.translate("sample-01")).toBe("unavailable");
        expect(model.store.reel("sample-01")?.ai.translation).toBeUndefined();
    });

    test("a sensitive caption is never sent", async () => {
        const model = await appWith();
        expect(await model.translate("sample-41")).toBe("unavailable");
        expect(network).not.toHaveBeenCalled();
    });

    test("a sensitive caption can be translated on the device", async () => {
        installOnDeviceModel();
        const model = await appWith();
        expect(await model.translate("sample-41")).toBe("translated");
        expect(model.store.reel("sample-41")?.ai.translation?.provenance.engine).toBe("NANO");
        expect(network).not.toHaveBeenCalled();
    });

    test("with no engine it reports that it can't", async () => {
        const model = await appWith({ env: {} });
        expect(await model.translate("sample-01")).toBe("unavailable");
    });

    test("an unknown reel is handled", async () => {
        const model = await appWith();
        expect(await model.translate("nope")).toBe("unavailable");
    });
});

describe("card chat", () => {
    test("a suggested question goes to the cloud as the creator's words", async () => {
        const model = await appWith();
        const reply = await model.chat("sample-08", "Make it vegetarian", true, [], () => undefined);
        expect(reply.text).toBe("A model's answer.");
        expect(reply.provenance?.route).toBe(Route.ONLY_IN_CLOUD);
        expect(sentBodies()[0]).toContain("Make it vegetarian");
    });

    test("a typed question stays on the device in Balanced", async () => {
        const model = await appWith();
        const reel = model.store.reel("sample-08");
        expect(model.typedQuestionWouldSend(reel!, "Can I freeze this?", [])).toBe(false);
        const reply = await model.chat("sample-08", "Can I freeze this?", false, [], () => undefined);
        expect(reply.provenance?.engine).toBe("RULES");
        expect(network).not.toHaveBeenCalled();
    });

    test("in Boost a typed question needs the person's say-so, then sends only itself and the card", async () => {
        const model = await appWith({ mode: PrivacyMode.BOOST });
        const reel = model.store.reel("sample-08");
        expect(model.typedQuestionWouldSend(reel!, "Can I freeze this?", [])).toBe(true);
        const history = [
            { role: "you" as const, text: "my private earlier question", suggested: false },
            { role: "munin" as const, text: "an earlier answer", suggested: false },
        ];
        await model.chat("sample-08", "Can I freeze this?", false, history, () => undefined);
        const [body] = sentBodies();
        expect(body).toContain("Can I freeze this?");
        expect(body).toContain("paneer");
        expect(body).not.toContain("my private earlier question");
    });

    test("a typed earlier turn keeps a later suggested question off the cloud in Balanced", async () => {
        const model = await appWith();
        const history = [{ role: "you" as const, text: "my private earlier question", suggested: false }];
        const reply = await model.chat("sample-08", "Make it vegetarian", true, history, () => undefined);
        expect(reply.provenance?.engine).toBe("RULES");
        expect(network).not.toHaveBeenCalled();
    });

    test("a sensitive card's chat never leaves, even for a suggested question", async () => {
        const model = await appWith();
        await model.chat("sample-40", "Summarize this in one line", true, [], () => undefined);
        expect(network).not.toHaveBeenCalled();
    });

    test("a reel that's gone gets a plain answer", async () => {
        const model = await appWith();
        const reply = await model.chat("nope", "Hello", false, [], () => undefined);
        expect(reply.text).toContain("no longer");
    });

    test("every kind has suggested questions", () => {
        for (const kind of ["RECIPE", "WORKOUT", "PRODUCT", "PLACE", "TUTORIAL", "OPINION", "GENERIC"]) {
            expect(suggestedQuestions(kind).length).toBeGreaterThan(0);
        }
    });
});

describe("Mirror narratives", () => {
    test("the rules write them when no model can", async () => {
        const model = await appWith();
        const narratives = await model.writeNarratives();
        expect(narratives.mirror.value).toMatch(/This week you watched/);
        expect(narratives.mirror.provenance.engine).toBe("RULES");
        expect(network).not.toHaveBeenCalled();
    });

    test("an on-device model writes them", async () => {
        installOnDeviceModel();
        const model = await appWith();
        const narratives = await model.writeNarratives();
        expect(narratives.mirror.value).toBe("A model's week.");
        expect(narratives.weekly.value).toBe("A model's comparison.");
    });

    test("they run once for the same totals", async () => {
        const device = installOnDeviceModel();
        const model = await appWith();
        await model.writeNarratives();
        const calls = device.prompts.length;
        await model.writeNarratives();
        expect(device.prompts).toHaveLength(calls);
    });

    test("in Boost with no engine, only totals are sent", async () => {
        const model = await appWith({ mode: PrivacyMode.BOOST });
        const narratives = await model.writeNarratives();
        expect(narratives.mirror.value).toBe("A model's week.");
        expect(network).toHaveBeenCalledTimes(2);
        for (const body of sentBodies()) {
            expect(body).toContain("reels: ");
            expect(body).not.toContain("@");
            expect(body).not.toContain("दाल");
        }
    });
});

describe("the Recall Challenge", () => {
    test("uses the rules' question when the model marks a made-up answer", async () => {
        installOnDeviceModel();
        const model = await appWith();
        const [fact] = model.startRound(5);
        const question = await model.question(fact!, 5);
        expect(question?.provenance.engine).toBe("RULES");
        expect(question?.value.options[question.value.answerIndex]).toBe(fact?.answer);
    });

    test("never sends a quiz fact to the cloud", async () => {
        const model = await appWith({ mode: PrivacyMode.BOOST });
        const [fact] = model.startRound(9);
        await model.question(fact!, 9);
        expect(network).not.toHaveBeenCalled();
    });

    test("a round has five questions", async () => {
        const model = await appWith();
        expect(model.startRound(1)).toHaveLength(5);
    });
});

describe("other open tabs", () => {
    function fakeChannel(): AppChannel & { sent: unknown[]; deliver: (data: unknown) => void } {
        const listeners: ((event: MessageEvent<unknown>) => void)[] = [];
        const sent: unknown[] = [];
        return {
            sent,
            postMessage: (message) => sent.push(message),
            addEventListener: (_type, listener) => listeners.push(listener),
            deliver: (data) => {
                for (const listener of listeners) listener({ data } as MessageEvent<unknown>);
            },
        };
    }

    test("a change of mode is told to them", async () => {
        const channel = fakeChannel();
        const model = await appWith({ channel });
        await model.setMode(PrivacyMode.SEALED);
        expect(channel.sent).toContainEqual({ type: "mode", mode: PrivacyMode.SEALED });
    });

    test("Sealed in another tab stops this one from sending", async () => {
        const channel = fakeChannel();
        const model = await appWith({ channel });
        channel.deliver({ type: "mode", mode: PrivacyMode.SEALED });
        await vi.waitFor(() => {
            expect(model.status.mode).toBe(PrivacyMode.SEALED);
        });
        expect(await model.translate("sample-01")).toBe("unavailable");
        expect(network).not.toHaveBeenCalled();
    });

    test("an unknown message changes nothing", async () => {
        const channel = fakeChannel();
        const model = await appWith({ channel });
        channel.deliver({ type: "mode", mode: "OPEN" });
        channel.deliver("noise");
        expect(model.status.mode).toBe(PrivacyMode.BALANCED);
    });

    test("an erase in another tab reloads this one", async () => {
        const channel = fakeChannel();
        const reload = vi.fn();
        await appWith({ channel, reload });
        channel.deliver({ type: "erased" });
        expect(reload).toHaveBeenCalledTimes(1);
    });

    test("a reel changed by the extension's service worker shows up here", async () => {
        const channel = fakeChannel();
        const factory = new IDBFactory();
        const model = await appWith({ channel, factory });
        const writer = await MemoryStore.openWriter({ indexedDB: factory, name: "test" });
        await writer.updateReel("sample-01", (latest) => (latest === null ? null : { ...latest, dwellSeconds: 777 }));
        writer.close();
        const listener = vi.fn();
        model.subscribe(listener);
        channel.deliver({ type: "reel-changed", id: "sample-01" });
        await vi.waitFor(() => {
            expect(model.store.reel("sample-01")?.dwellSeconds).toBe(777);
        });
        expect(listener).toHaveBeenCalled();
    });

    test("a reel deleted by the service worker goes from here too", async () => {
        const channel = fakeChannel();
        const factory = new IDBFactory();
        const model = await appWith({ channel, factory });
        const writer = await MemoryStore.openWriter({ indexedDB: factory, name: "test" });
        await writer.updateReel("sample-01", () => null);
        writer.close();
        channel.deliver({ type: "reel-changed", id: "sample-01" });
        await vi.waitFor(() => {
            expect(model.store.reel("sample-01")).toBeNull();
        });
    });

    test("a change message with no id changes nothing", async () => {
        const channel = fakeChannel();
        const model = await appWith({ channel });
        const before = model.reels.length;
        channel.deliver({ type: "reel-changed" });
        channel.deliver({ type: "reel-changed", id: 7 });
        expect(model.reels).toHaveLength(before);
    });

    test("an AI result lands on the latest copy, keeping watch time added while it ran", async () => {
        const factory = new IDBFactory();
        const model = await appWith({ factory });
        const writer = await MemoryStore.openWriter({ indexedDB: factory, name: "test" });
        await writer.updateReel("sample-02", (latest) => (latest === null ? null : { ...latest, dwellSeconds: 777 }));
        writer.close();
        expect(model.store.reel("sample-02")?.dwellSeconds).not.toBe(777);
        await model.readReel("sample-02");
        const reel = model.store.reel("sample-02");
        expect(reel?.dwellSeconds).toBe(777);
        expect(reel?.ai.readAt).toBeDefined();
    });
});

describe("the order reels are read in", () => {
    const reel = (id: string, saved: boolean, watchedAt: number) =>
        ({ id, saved, rewatched: false, watchedAt }) as Parameters<typeof catchUpOrder>[0][number];
    const reels = [reel("a", false, 30), reel("b", true, 20), reel("c", false, 10)];

    test("on the device, what was saved goes first", () => {
        expect(catchUpOrder(reels, false).map((item) => item.id)).toEqual(["b", "a", "c"]);
    });

    test("when the cloud may run, being saved doesn't move a reel forward", () => {
        expect(catchUpOrder(reels, true, () => 0.999).map((item) => item.id)).toEqual(["a", "b", "c"]);
    });
});

describe("the ledger", () => {
    test("a row that can't be stored stops the request", async () => {
        const model = await appWith();
        vi.spyOn(model.store, "appendEvent").mockRejectedValue(new Error("disk full"));
        expect(await model.translate("sample-01")).toBe("unavailable");
        expect(network).not.toHaveBeenCalled();
        expect(model.error).toContain("ledger");
    });

    test("a send and its result are one row", async () => {
        const model = await appWith();
        await model.translate("sample-01");
        await vi.waitFor(() => {
            expect(model.events[0]?.status).toBe("model");
        });
        expect(model.events).toHaveLength(1);
    });

    test("clearing the list remembers when", async () => {
        const model = await appWith();
        expect(model.ledgerClearedAt).toBeNull();
        await model.clearLedger();
        expect(model.ledgerClearedAt).not.toBeNull();
    });
});

describe("modes and data", () => {
    test("Sealed sends nothing for any task", async () => {
        const model = await appWith({ mode: PrivacyMode.SEALED });
        await model.ask("What was that dal recipe?", () => undefined);
        await model.translate("sample-01");
        await model.chat("sample-08", "Make it vegetarian", true, [], () => undefined);
        await model.writeNarratives();
        expect(network).not.toHaveBeenCalled();
        expect(model.status.cloud.kind).toBe("sealed");
    });

    test("removing the sample leaves an empty memory", async () => {
        const model = await appWith();
        await model.removeSample();
        expect(model.reels).toEqual([]);
        expect(model.onboarded).toBe(true);
    });

    test("every model call is on the ledger", async () => {
        const model = await appWith();
        await model.translate("sample-01");
        await vi.waitFor(() => {
            expect(model.events).toHaveLength(1);
        });
        expect(model.events[0]?.task).toBe("TRANSLATE");
        await model.clearLedger();
        expect(model.events).toEqual([]);
    });

    test("erasing everything leaves a fresh store", async () => {
        const factory = new IDBFactory();
        const model = await appWith({ factory });
        await model.eraseEverything();
        opened = [];
        const fresh = await appWith({ factory, onboard: false });
        expect(fresh.onboarded).toBe(false);
        expect(fresh.reels).toEqual([]);
    });

    test("whatever must stop before an erase stops first", async () => {
        const order: string[] = [];
        const model = await appWith({
            beforeErase: () => {
                order.push(model.store.reels.length > 0 ? "stopped with the memory intact" : "too late");
                return Promise.resolve();
            },
        });
        await model.eraseEverything();
        expect(order).toEqual(["stopped with the memory intact"]);
        opened = [];
    });

    test("first run can start with an empty memory", async () => {
        const model = await appWith({ onboard: false });
        await model.completeFirstRun(PrivacyMode.BALANCED, false);
        expect(model.onboarded).toBe(true);
        expect(model.reels).toEqual([]);
        expect(model.status.mode).toBe(PrivacyMode.BALANCED);
    });

    test("tells subscribers when something changes", async () => {
        const model = await appWith();
        const listener = vi.fn();
        const unsubscribe = model.subscribe(listener);
        await model.setMode(PrivacyMode.SEALED);
        expect(listener).toHaveBeenCalled();
        listener.mockClear();
        unsubscribe();
        await model.setMode(PrivacyMode.BALANCED);
        expect(listener).not.toHaveBeenCalled();
    });
});

describe("addresses", () => {
    test.each([
        ["/", "", null, { name: "home" }],
        ["/", "#/", null, { name: "home" }],
        ["/", "#/ask", { question: "dal recipe" }, { name: "ask", query: "dal recipe" }],
        ["/", "#/ask", null, { name: "ask", query: "" }],
        ["/", "#/cards?kind=RECIPE", null, { name: "cards", kind: "RECIPE" }],
        ["/", "#/cards", null, { name: "cards", kind: null }],
        ["/", "#/cards/sample-01", null, { name: "card", id: "sample-01" }],
        ["/", "#/mirror", null, { name: "mirror" }],
        ["/", "#/challenge", null, { name: "challenge" }],
        ["/", "#/privacy", null, { name: "privacy", section: null }],
        ["/", "#/privacy/engines", null, { name: "privacy", section: "engines" }],
        ["/", "#/nope", null, { name: "not-found" }],
        ["/", "#/cards/a/b", null, { name: "not-found" }],
        ["/old/link", "", null, { name: "not-found" }],
    ])("%s%s", (path, hash, state, screen) => {
        expect(parseScreen(path, hash, state)).toEqual(screen);
    });

    test("a question in a query string is ignored, so no link can carry one", () => {
        expect(parseScreen("/", "#/ask?q=my%20question", null)).toEqual({ name: "ask", query: "" });
    });

    test("under a base path the app answers only there, and the landing page keeps the root", () => {
        setAppBase("/app");
        try {
            expect(parseScreen("/app/", "#/cards", null)).toEqual({ name: "cards", kind: null });
            expect(parseScreen("/app/index.html", "", null)).toEqual({ name: "home" });
            expect(parseScreen("/", "#/cards", null)).toEqual({ name: "not-found" });
            expect(parseScreen("/app/no/such/page", "", null)).toEqual({ name: "not-found" });
        } finally {
            setAppBase("/");
        }
    });
});
