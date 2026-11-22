// These tests run the real Firebase AI Logic SDK. Only its two edges are fake: `LanguageModel` and the network.

import { deleteApp, getApps } from "firebase/app";
import { getAI, getGenerativeModel, GoogleAIBackend, InferenceMode } from "firebase/ai";
import { initializeApp } from "firebase/app";
import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { AiTask, PrivacyMode, ReasonCode, Route, SensitivityLevel } from "@munin/router";
import {
    AI_LOGIC_HOST,
    DailyBudget,
    DEFAULT_REMOTE_VALUES,
    devicePrompt,
    EgressBlockedError,
    EgressGuard,
    FirebaseBootstrap,
    MinimizedText,
    ModelHandles,
    MuninAi,
    OnDeviceUnavailableError,
    PrivateText,
    PublicText,
    createGemmaLanguageModel,
    type AiEvent,
    type BudgetStore,
    type CloudStartup,
    type LanguageModelProvider,
    type TaskRequest,
} from "../src/index.ts";
import { FakeGemmaRuntime, geminiResponse, geminiStream, MemoryDirectory } from "./helpers.ts";

const CLOUD_ENV = {
    VITE_FIREBASE_API_KEY: "test-key",
    VITE_FIREBASE_APP_ID: "1:1:web:1",
    VITE_FIREBASE_PROJECT_ID: "test-project",
    VITE_FIREBASE_APPCHECK_DEBUG_TOKEN: "test-token",
};

const SUMMARY = JSON.stringify({ summary: "A quick dal.", topics: ["cooking"] });
const startup: CloudStartup = {
    activateAppCheck: () => Promise.resolve(),
    fetchRemoteValues: () => Promise.reject(new Error("offline in tests")),
};

function memoryStore(): BudgetStore {
    const values = new Map<string, string>();
    return {
        getItem: (key) => values.get(key) ?? null,
        setItem: (key, value) => {
            values.set(key, value);
        },
    };
}

let network: ReturnType<typeof vi.fn<typeof fetch>>;
let events: AiEvent[];

beforeEach(() => {
    events = [];
    network = vi.fn<typeof fetch>(() => Promise.resolve(geminiResponse(SUMMARY)));
    vi.stubGlobal("fetch", network);
    vi.stubGlobal("window", globalThis);
    vi.stubGlobal("navigator", {
        onLine: true,
        storage: { getDirectory: () => Promise.resolve(new MemoryDirectory()) },
    });
});

afterEach(async () => {
    delete (globalThis as { LanguageModel?: unknown }).LanguageModel;
    vi.unstubAllGlobals();
    await Promise.all(getApps().map((app) => deleteApp(app)));
});

function aiWith(options: { mode?: PrivacyMode; env?: Record<string, unknown>; budget?: BudgetStore } = {}): MuninAi {
    return new MuninAi({
        env: options.env ?? CLOUD_ENV,
        scope: globalThis,
        mode: options.mode ?? PrivacyMode.BALANCED,
        budgetStore: options.budget ?? memoryStore(),
        onEvent: (event) => {
            events.push(event);
        },
        gemmaRuntime: new FakeGemmaRuntime(),
        cloudStartup: startup,
    });
}

/** Puts a working on-device model on the page, as Chrome's built-in or as the Gemma bridge would. */
function installModel(...replies: (string | Error)[]): FakeGemmaRuntime {
    const runtime = new FakeGemmaRuntime(...replies);
    (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = createGemmaLanguageModel(runtime);
    return runtime;
}

const caption = (text = "Quick dal tadka with cumin and garlic"): TaskRequest<"REEL_SUMMARY"> => ({
    task: AiTask.REEL_SUMMARY,
    vars: { caption: new PublicText(text) },
    fallback: () => ({ summary: "rules summary", topics: [] }),
});

const answer = (question: string): TaskRequest<"ANSWER"> => ({
    task: AiTask.ANSWER,
    vars: { question: PrivateText.of(question), memories: PrivateText.of("[1] Dal tadka") },
    fallback: () => "rules answer",
});

function sentBodies(): string[] {
    return network.mock.calls.map(([, init]) => init?.body as string);
}

describe("the four inference modes through the real SDK", () => {
    test("PREFER_ON_DEVICE runs on the device and sends nothing", async () => {
        const runtime = installModel(SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("model");
        expect(outcome.value).toEqual({ summary: "A quick dal.", topics: ["cooking"] });
        expect(outcome.event).toMatchObject({
            route: Route.PREFER_ON_DEVICE,
            engine: "NANO",
            modelId: "gemini-nano",
            inferenceMode: InferenceMode.PREFER_ON_DEVICE,
            sends: [],
        });
        expect(runtime.requests[0]?.system).toContain("summarize");
        expect(network).not.toHaveBeenCalled();
    });

    test("ONLY_ON_DEVICE keeps private text on the device", async () => {
        const runtime = installModel("From [1].");
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(answer("what was that dal recipe"));
        expect(outcome.value).toBe("From [1].");
        expect(outcome.event).toMatchObject({
            route: Route.ON_DEVICE_ONLY,
            inferenceMode: InferenceMode.ONLY_ON_DEVICE,
            reasons: [ReasonCode.STAYED_PRIVATE_DATA],
        });
        expect(runtime.requests).toHaveLength(1);
        expect(network).not.toHaveBeenCalled();
    });

    test("PREFER_IN_CLOUD sends a translation and records the exact payload", async () => {
        installModel();
        network.mockImplementation(() =>
            Promise.resolve(geminiResponse('{"sourceLanguage":"hi","englishText":"Make dal","notes":null}')),
        );
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run({
            task: AiTask.TRANSLATE,
            vars: { caption: new PublicText("दाल तड़का बनाने का आसान तरीका") },
            fallback: () => ({ sourceLanguage: "hi", englishText: "", notes: null }),
        });
        expect(outcome.event).toMatchObject({
            route: Route.PREFER_IN_CLOUD,
            engine: "CLOUD",
            modelId: "gemini-3.5-flash-lite",
            inferenceMode: InferenceMode.PREFER_IN_CLOUD,
            reasons: [ReasonCode.CLOUD_TRANSLATION],
        });
        const [send] = outcome.event.sends;
        expect(send?.host).toBe(AI_LOGIC_HOST);
        expect(send?.payload).toBe(sentBodies()[0]);
        expect(send?.payload).toContain("दाल तड़का");
        expect(send?.bytes).toBe(new TextEncoder().encode(send?.payload).length);
        expect(send?.sha256).toMatch(/^[0-9a-f]{64}$/);
    });

    test("PREFER_IN_CLOUD falls back to the device when the cloud can't be reached", async () => {
        const runtime = installModel('{"sourceLanguage":"hi","englishText":"Make dal","notes":null}');
        network.mockImplementation(() => Promise.reject(new TypeError("Failed to fetch")));
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run({
            task: AiTask.TRANSLATE,
            vars: { caption: new PublicText("दाल तड़का बनाने का आसान तरीका") },
            fallback: () => ({ sourceLanguage: "hi", englishText: "", notes: null }),
        });
        expect(outcome.status).toBe("model");
        expect(outcome.event.engine).toBe("NANO");
        expect(runtime.requests).toHaveLength(1);
        // The attempt is on the record even though it failed: the data may have left.
        expect(outcome.event.sends).toHaveLength(1);
    });

    test("ONLY_IN_CLOUD serves a suggested card question with the chat model", async () => {
        const runtime = installModel();
        network.mockImplementation(() => Promise.resolve(geminiResponse("Use tofu.")));
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run({
            task: AiTask.CARD_CHAT,
            vars: {
                card: new PublicText("Paneer curry: paneer, tomato"),
                history: new PublicText("(none)"),
                question: new PublicText("What can replace this ingredient?"),
            },
            fallback: () => "rules",
        });
        expect(outcome.value).toBe("Use tofu.");
        expect(outcome.event).toMatchObject({
            route: Route.ONLY_IN_CLOUD,
            engine: "CLOUD",
            modelId: "gemini-4-hydrogen",
            reasons: [ReasonCode.CLOUD_CHAT],
        });
        expect(network.mock.calls[0]?.[0] as string).toContain("gemini-4-hydrogen");
        expect(runtime.requests).toHaveLength(0);
    });

    test("a cloud request carries the system prompt and the schema", async () => {
        const ai = aiWith();
        await ai.start();
        await ai.inference.run(caption());
        const body = JSON.parse(sentBodies()[0] ?? "{}") as {
            systemInstruction?: { parts?: { text?: string }[] };
            generationConfig?: { responseMimeType?: string; responseSchema?: unknown; maxOutputTokens?: number };
        };
        expect(body.systemInstruction?.parts?.[0]?.text).toContain("summarize");
        expect(body.generationConfig?.responseMimeType).toBe("application/json");
        expect(body.generationConfig?.responseSchema).toBeDefined();
        expect(body.generationConfig?.maxOutputTokens).toBe(128);
    });
});

describe("the privacy gates", () => {
    test("with no on-device model, private text never reaches the network", async () => {
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(answer("what did I watch about rent"));
        expect(outcome.status).toBe("rules");
        expect(outcome.value).toBe("rules answer");
        expect(outcome.event.route).toBe(Route.RULES);
        expect(network).not.toHaveBeenCalled();
    });

    test("the SDK's own silent fallback is real, and the guard stops it", async () => {
        // ONLY_ON_DEVICE with no LanguageModel: the SDK skips the device and calls the cloud.
        const guard = new EgressGuard(globalThis);
        guard.install();
        const app = initializeApp({ apiKey: "k", appId: "a", projectId: "p" }, "raw-sdk");
        const model = getGenerativeModel(getAI(app, { backend: new GoogleAIBackend() }), {
            mode: InferenceMode.ONLY_ON_DEVICE,
        });
        await expect(model.generateContent("my private question")).rejects.toThrow(/no routing decision/);
        expect(network).not.toHaveBeenCalled();
        guard.uninstall();
    });

    test("the on-device handle refuses to start with no engine", () => {
        const handles = new ModelHandles({
            bootstrap: new FirebaseBootstrap(null, startup),
            remote: () => DEFAULT_REMOTE_VALUES,
            scope: {},
        });
        const prompt = devicePrompt(AiTask.ANSWER, {
            question: PrivateText.of("what was that recipe"),
            memories: PrivateText.of("[1] Dal tadka"),
        });
        expect(() => handles.onlyOnDevice(prompt, "en")).toThrow(OnDeviceUnavailableError);
    });

    test("a health caption stays on the device even in Boost", async () => {
        const runtime = installModel(SUMMARY);
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const outcome = await ai.inference.run(caption("Managing diabetes with a low GI breakfast"));
        expect(outcome.event).toMatchObject({
            route: Route.ON_DEVICE_ONLY,
            reasons: [ReasonCode.STAYED_SENSITIVE],
        });
        expect(runtime.requests).toHaveLength(1);
        expect(network).not.toHaveBeenCalled();
    });

    test("a stored sensitivity wins over clean-looking text", async () => {
        installModel(SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run({
            ...caption("A caption with nothing in it"),
            storedSensitivity: SensitivityLevel.SENSITIVE,
        });
        expect(outcome.event.route).toBe(Route.ON_DEVICE_ONLY);
        expect(network).not.toHaveBeenCalled();
    });

    test("anything about a child is refused and never processed", async () => {
        const runtime = installModel();
        const ai = aiWith();
        await ai.start();
        const fallback = vi.fn(() => "x");
        const outcome = await ai.inference.run({ ...answer("what helps my daughter sleep"), fallback });
        expect(outcome.status).toBe("refused");
        expect(outcome.value).toBeNull();
        expect(fallback).not.toHaveBeenCalled();
        expect(runtime.requests).toHaveLength(0);
        expect(network).not.toHaveBeenCalled();
    });

    test("Sealed mode sends nothing, even for public text with no model", async () => {
        const ai = aiWith({ mode: PrivacyMode.SEALED });
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(outcome.event.reasons).toContain(ReasonCode.STAYED_SEALED);
        expect(network).not.toHaveBeenCalled();
        expect(ai.status.cloud.kind).toBe("sealed");
    });

    test("Sealed mode blocks any fetch to another origin", async () => {
        const ai = aiWith({ mode: PrivacyMode.SEALED });
        await ai.start();
        await expect(fetch("https://example.test/anything")).rejects.toBeInstanceOf(EgressBlockedError);
        expect(network).not.toHaveBeenCalled();
    });

    test("leaving Sealed mode restores the cloud", async () => {
        const ai = aiWith({ mode: PrivacyMode.SEALED });
        await ai.start();
        await ai.setMode(PrivacyMode.BALANCED);
        expect(ai.status.cloud.kind).toBe("ready");
        const outcome = await ai.inference.run(caption());
        expect(outcome.event.engine).toBe("CLOUD");
        expect(network).toHaveBeenCalledTimes(1);
    });

    test("entering Sealed mode cuts the cloud at once", async () => {
        const ai = aiWith();
        await ai.start();
        await ai.inference.run(caption());
        expect(network).toHaveBeenCalledTimes(1);
        await ai.setMode(PrivacyMode.SEALED);
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(network).toHaveBeenCalledTimes(1);
    });

    test("with no Firebase project the app still answers, and says the cloud isn't configured", async () => {
        const ai = aiWith({ env: {} });
        await ai.start();
        expect(ai.status.cloud.kind).toBe("not-configured");
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(outcome.value).toEqual({ summary: "rules summary", topics: [] });
        expect(network).not.toHaveBeenCalled();
    });

    test("an on-device model still works with no Firebase project", async () => {
        installModel(SUMMARY);
        const ai = aiWith({ env: {} });
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("model");
        expect(outcome.event.engine).toBe("NANO");
        expect(network).not.toHaveBeenCalled();
    });
});

describe("Boost", () => {
    const narrative = (): TaskRequest<"MIRROR_NARRATIVE"> => ({
        task: AiTask.MIRROR_NARRATIVE,
        vars: { totals: PrivateText.aggregate("recipes: 4\nworkouts: 2") },
        minimized: { totals: MinimizedText.totals({ recipes: 4, workouts: 2 }) },
        fallback: () => "rules narrative",
    });

    test("in Balanced, totals stay on the device", async () => {
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(narrative());
        expect(outcome.status).toBe("rules");
        expect(network).not.toHaveBeenCalled();
    });

    test("in Boost with no model, only the minimized totals are sent", async () => {
        network.mockImplementation(() => Promise.resolve(geminiResponse("A week of recipes.")));
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const outcome = await ai.inference.run(narrative());
        expect(outcome.value).toBe("A week of recipes.");
        expect(outcome.event).toMatchObject({
            route: Route.ONLY_IN_CLOUD,
            reasons: [ReasonCode.CLOUD_MINIMIZED_BOOST],
        });
        expect(sentBodies()[0]).toContain("recipes: 4");
    });

    test("in Boost with a model, totals stay on the device", async () => {
        installModel("A week of recipes.");
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const outcome = await ai.inference.run(narrative());
        expect(outcome.event.route).toBe(Route.ON_DEVICE_ONLY);
        expect(network).not.toHaveBeenCalled();
    });

    test("a private task with no minimized form is never sent", async () => {
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const outcome = await ai.inference.run(answer("what was that dal recipe"));
        expect(outcome.status).toBe("rules");
        expect(network).not.toHaveBeenCalled();
    });

    test("a minimizable private task sends only the question", async () => {
        network.mockImplementation(() =>
            Promise.resolve(
                geminiResponse(
                    '{"keywords":["dal"],"expansions":[],"creators":[],"topics":[],"kinds":[],"timeWindow":"ANY","language":"en"}',
                ),
            ),
        );
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const question = PrivateText.of("that dal recipe");
        const outcome = await ai.inference.run({
            task: AiTask.QUERY_PLAN,
            vars: { question },
            minimized: { question: MinimizedText.question(question) },
            fallback: () => ({
                keywords: [],
                expansions: [],
                creators: [],
                topics: [],
                kinds: [],
                timeWindow: "ANY",
                language: "en",
            }),
        });
        expect(outcome.event.reasons).toEqual([ReasonCode.CLOUD_MINIMIZED_BOOST]);
        expect(sentBodies()[0]).toContain("that dal recipe");
    });
});

describe("the sensitivity screen", () => {
    const korean = "오늘의 간단한 김치찌개 레시피";

    test("a language the lexicons can't read is screened on the device before it may go", async () => {
        const runtime = installModel('{"category":"NONE","confidence":0.9}', SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption(korean));
        expect(runtime.requests[0]?.system).toContain("screen text");
        expect(outcome.status).toBe("model");
        expect(events.map((event) => event.task)).toEqual([AiTask.SENSITIVITY_SCREEN, AiTask.REEL_SUMMARY]);
        expect(network).not.toHaveBeenCalled();
    });

    test("a sensitive verdict keeps it on the device", async () => {
        installModel('{"category":"HEALTH","confidence":0.9}', SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption(korean));
        expect(outcome.event.route).toBe(Route.ON_DEVICE_ONLY);
        expect(outcome.event.reasons).toEqual([ReasonCode.STAYED_SENSITIVE]);
        expect(network).not.toHaveBeenCalled();
    });

    test("a screen that fails keeps it on the device", async () => {
        installModel("no idea", "still no idea", SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption(korean));
        expect(outcome.event.route).toBe(Route.ON_DEVICE_ONLY);
        expect(network).not.toHaveBeenCalled();
    });

    test("with no engine to screen it, it never goes to the cloud", async () => {
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption(korean));
        expect(outcome.status).toBe("rules");
        expect(outcome.event.reasons).toContain(ReasonCode.STAYED_UNKNOWN_SENSITIVITY);
        expect(network).not.toHaveBeenCalled();
    });
});

describe("structured output and failure", () => {
    test("repairs a malformed reply once, on the same engine", async () => {
        const runtime = installModel("not json at all", SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("model");
        expect(runtime.requests).toHaveLength(2);
        expect(runtime.requests[1]?.input).toContain("could not be used");
        expect(network).not.toHaveBeenCalled();
    });

    test("after a failed repair on private data, it falls back to the rules and stays on the device", async () => {
        const runtime = installModel("nope", "still nope");
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run({
            task: AiTask.QUERY_PLAN,
            vars: { question: PrivateText.of("that dal recipe") },
            fallback: () => ({
                keywords: ["dal"],
                expansions: [],
                creators: [],
                topics: [],
                kinds: [],
                timeWindow: "ANY",
                language: "en",
            }),
        });
        expect(outcome.status).toBe("rules");
        expect(outcome.event.engine).toBe("RULES");
        expect(outcome.event.reasons).toContain(ReasonCode.RULES_NO_MODEL);
        expect(runtime.requests).toHaveLength(2);
        expect(network).not.toHaveBeenCalled();
    });

    test("a device failure on public text moves to the cloud and says why", async () => {
        installModel(new Error("GPU lost"));
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.event).toMatchObject({
            engine: "CLOUD",
            inferenceMode: InferenceMode.ONLY_IN_CLOUD,
            reasons: [ReasonCode.CLOUD_ON_DEVICE_FAILED],
        });
        expect(network).toHaveBeenCalledTimes(1);
    });

    test("a device failure on private text never moves to the cloud", async () => {
        installModel(new Error("GPU lost"));
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(answer("what was that dal recipe"));
        expect(outcome.status).toBe("rules");
        expect(network).not.toHaveBeenCalled();
    });

    test("when both the device and the cloud fail, the rules answer and the attempt is recorded", async () => {
        installModel(new Error("GPU lost"));
        network.mockImplementation(() => Promise.resolve(new Response("{}", { status: 500 })));
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(outcome.value).toEqual({ summary: "rules summary", topics: [] });
        expect(outcome.event.sends).toHaveLength(1);
    });

    test("reports a request in the air, and when it lands", async () => {
        let release: (() => void) | undefined;
        network.mockImplementation(
            () =>
                new Promise((resolve) => {
                    release = () => {
                        resolve(geminiResponse(SUMMARY));
                    };
                }),
        );
        const ai = aiWith();
        await ai.start();
        const seen: number[] = [];
        ai.subscribe(() => seen.push(ai.inFlight));
        const running = ai.inference.run(caption());
        await vi.waitFor(() => {
            expect(ai.inFlight).toBe(1);
        });
        release?.();
        await running;
        expect(ai.inFlight).toBe(0);
        expect(seen).toContain(1);
        expect(seen.at(-1)).toBe(0);
    });

    test("every call writes one ledger event", async () => {
        installModel(SUMMARY, "From [1].");
        const ai = aiWith();
        await ai.start();
        await ai.inference.run(caption());
        await ai.inference.run(answer("that recipe"));
        expect(events).toHaveLength(2);
        expect(events.every((event) => event.id !== "" && event.latencyMs >= 0)).toBe(true);
    });

    test("calls run one at a time", async () => {
        const order: string[] = [];
        let releaseFirst: (() => void) | undefined;
        const first = new Promise<void>((resolve) => {
            releaseFirst = resolve;
        });
        (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = {
            availability: () => Promise.resolve("available"),
            create: () =>
                Promise.resolve({
                    prompt: async (input) => {
                        const text = JSON.stringify(input);
                        const name = text.includes("alpha") ? "alpha" : "beta";
                        order.push(`${name} start`);
                        if (name === "alpha") await first;
                        order.push(`${name} end`);
                        return "ok";
                    },
                    promptStreaming: () => new ReadableStream(),
                    measureInputUsage: () => Promise.resolve(0),
                    destroy: () => undefined,
                }),
        };
        const ai = aiWith();
        await ai.start();
        const a = ai.inference.run(answer("alpha"));
        const b = ai.inference.run(answer("beta"));
        await vi.waitFor(() => {
            expect(order).toEqual(["alpha start"]);
        });
        releaseFirst?.();
        await Promise.all([a, b]);
        expect(order).toEqual(["alpha start", "alpha end", "beta start", "beta end"]);
    });
});

describe("streaming", () => {
    test("streams an on-device answer through the SDK", async () => {
        installModel("From memory one [1].");
        const ai = aiWith();
        await ai.start();
        const seen: string[] = [];
        const outcome = await ai.inference.stream(answer("that recipe"), (text) => seen.push(text));
        expect(outcome.value).toBe("From memory one [1].");
        expect(seen.length).toBeGreaterThan(1);
        expect(seen.at(-1)).toBe("From memory one [1].");
    });

    test("streams a cloud answer", async () => {
        network.mockImplementation(() => Promise.resolve(geminiStream("Use ", "tofu.")));
        const ai = aiWith();
        await ai.start();
        const seen: string[] = [];
        const outcome = await ai.inference.stream(
            {
                task: AiTask.CARD_CHAT,
                vars: {
                    card: new PublicText("Paneer curry"),
                    history: new PublicText("(none)"),
                    question: new PublicText("What can replace this ingredient?"),
                },
                fallback: () => "rules",
            },
            (text) => seen.push(text),
        );
        expect(outcome.value).toBe("Use tofu.");
        expect(seen).toEqual(["Use ", "Use tofu."]);
        expect(outcome.event.sends).toHaveLength(1);
    });

    test("a stream with no engine gives the rules' answer", async () => {
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.stream(answer("that recipe"), () => undefined);
        expect(outcome.value).toBe("rules answer");
    });
});

describe("the daily budget", () => {
    test("counts each send and stops the cloud when it runs out", async () => {
        const budget = memoryStore();
        const ai = aiWith({ budget });
        await ai.start();
        expect(ai.status.budgetLeft).toBe(300);
        await ai.inference.run(caption());
        expect(ai.status.budgetLeft).toBe(299);
        const saved = JSON.parse(budget.getItem("munin.cloud-budget") ?? "{}") as { day: string };
        budget.setItem("munin.cloud-budget", JSON.stringify({ day: saved.day, used: 300 }));
        expect(ai.status.cloud.kind).toBe("over-budget");
        network.mockClear();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(network).not.toHaveBeenCalled();
    });

    test("resets on a new day", () => {
        const store = memoryStore();
        let day = "2026-11-20";
        const budget = new DailyBudget(store, () => day);
        budget.spend();
        budget.spend();
        expect(budget.used()).toBe(2);
        day = "2026-11-21";
        expect(budget.used()).toBe(0);
    });

    test("a corrupted record counts as nothing spent", () => {
        const store = memoryStore();
        store.setItem("munin.cloud-budget", "{not json");
        expect(new DailyBudget(store).used()).toBe(0);
    });
});

describe("engine detection", () => {
    test("a request made before detection finishes waits for it", async () => {
        const runtime = installModel(SUMMARY);
        const ai = aiWith();
        // No start(): the first request is what finds the engine.
        const outcome = await ai.inference.run(caption());
        expect(outcome.event.engine).toBe("NANO");
        expect(runtime.requests).toHaveLength(1);
        expect(network).not.toHaveBeenCalled();
    });

    test("a browser that never answers doesn't hold a request forever", async () => {
        vi.useFakeTimers();
        try {
            (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = {
                availability: () => new Promise(() => undefined),
                create: () => Promise.reject(new Error("not used")),
            };
            const ai = aiWith({ env: {} });
            const running = ai.inference.run(answer("that recipe"));
            await vi.advanceTimersByTimeAsync(5000);
            const outcome = await running;
            expect(outcome.status).toBe("rules");
        } finally {
            vi.useRealTimers();
        }
    });
});

describe("the ledger comes first", () => {
    const stored = (id: string): AiEvent | undefined => events.filter((event) => event.id === id).at(-1);

    test("a request's row is stored before the request leaves", async () => {
        let rowsAtSend = -1;
        network.mockImplementation(() => {
            rowsAtSend = events.length;
            return Promise.resolve(geminiResponse(SUMMARY));
        });
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(rowsAtSend).toBe(1);
        expect(events[0]).toMatchObject({ status: "sending", engine: "CLOUD" });
        expect(events[0]?.sends).toHaveLength(1);
        await vi.waitFor(() => {
            expect(stored(outcome.event.id)?.status).toBe("model");
        });
        expect(events[0]?.id).toBe(outcome.event.id);
    });

    test("if the row can't be stored, nothing is sent", async () => {
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => Promise.reject(new Error("disk full")),
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: startup,
        });
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(outcome.event.sends).toEqual([]);
        expect(network).not.toHaveBeenCalled();
        expect(ai.status.budgetLeft).toBe(300);
    });

    test("a request that never returns still leaves its row", async () => {
        network.mockImplementation(() => new Promise(() => undefined));
        const ai = aiWith();
        await ai.start();
        void ai.inference.run(caption());
        await vi.waitFor(() => {
            expect(events[0]?.status).toBe("sending");
        });
        expect(events[0]?.sends[0]?.payload).toContain("Quick dal tadka");
    });
});

describe("text the lexicons can't read", () => {
    const planning = (question: string): TaskRequest<"QUERY_PLAN"> => {
        const typed = PrivateText.of(question);
        return {
            task: AiTask.QUERY_PLAN,
            vars: { question: typed },
            minimized: { question: MinimizedText.question(typed) },
            fallback: () => ({
                keywords: [],
                expansions: [],
                creators: [],
                topics: [],
                kinds: [],
                timeWindow: "ANY",
                language: "und",
            }),
        };
    };

    test("a question in German stays here even in Boost with no model", async () => {
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const outcome = await ai.inference.run(planning("Ich habe Krebs, was soll ich essen?"));
        expect(outcome.status).toBe("rules");
        expect(outcome.event.reasons).toContain(ReasonCode.STAYED_UNKNOWN_SENSITIVITY);
        expect(network).not.toHaveBeenCalled();
    });

    test("an English question in Boost can still go", async () => {
        network.mockImplementation(() =>
            Promise.resolve(
                geminiResponse(
                    '{"keywords":["dal"],"expansions":[],"creators":[],"topics":[],"kinds":[],"timeWindow":"ANY","language":"en"}',
                ),
            ),
        );
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        await ai.inference.run(planning("What was that dal recipe?"));
        expect(network).toHaveBeenCalledTimes(1);
    });

    test("English card text doesn't vouch for a question in another language", async () => {
        const ai = aiWith({ mode: PrivacyMode.BOOST });
        await ai.start();
        const question = PrivateText.of("Ich habe Krebs, darf ich das essen?");
        const card = new PublicText("The dal with cumin and garlic that you can make in a pot");
        await ai.inference.run({
            task: AiTask.CARD_CHAT,
            vars: { card, history: new PublicText("(none)"), question },
            minimized: {
                card: MinimizedText.cardFields(card),
                history: MinimizedText.literal("(none)"),
                question: MinimizedText.question(question),
            },
            fallback: () => "rules",
        });
        expect(network).not.toHaveBeenCalled();
    });

    test("a caption in French is screened on the device before it may go", async () => {
        const runtime = installModel('{"category":"HEALTH","confidence":0.9}', SUMMARY);
        const ai = aiWith();
        await ai.start();
        const outcome = await ai.inference.run(caption("Je vis seule depuis deux ans, voici mon quotidien"));
        expect(runtime.requests[0]?.system).toContain("screen text");
        expect(outcome.event.route).toBe(Route.ON_DEVICE_ONLY);
        expect(network).not.toHaveBeenCalled();
    });
});

describe("App Check", () => {
    function aiCounting(activate: CloudStartup["activateAppCheck"]): MuninAi {
        return new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: (event) => {
                events.push(event);
            },
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: { ...startup, activateAppCheck: activate },
        });
    }

    test("doesn't wake for a request the device will answer", async () => {
        installModel(SUMMARY);
        const activate = vi.fn(() => Promise.resolve());
        const ai = aiCounting(activate);
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.event.inferenceMode).toBe(InferenceMode.PREFER_ON_DEVICE);
        expect(outcome.event.engine).toBe("NANO");
        expect(activate).not.toHaveBeenCalled();
        expect(network).not.toHaveBeenCalled();
    });

    test("is ready before the first cloud request", async () => {
        const order: string[] = [];
        network.mockImplementation(() => {
            order.push("request");
            return Promise.resolve(geminiResponse(SUMMARY));
        });
        const ai = aiCounting(() => {
            order.push("app-check");
            return Promise.resolve();
        });
        await ai.start();
        await ai.inference.run(caption());
        expect(order).toEqual(["app-check", "request"]);
    });

    test("starts once, however many requests follow", async () => {
        const activate = vi.fn(() => Promise.resolve());
        const ai = aiCounting(activate);
        await ai.start();
        await ai.inference.run(caption());
        await ai.inference.run(caption());
        expect(activate).toHaveBeenCalledTimes(1);
    });

    test("if it can't start, public text still runs on the device", async () => {
        const runtime = installModel('{"sourceLanguage":"hi","englishText":"Make dal","notes":null}');
        const ai = aiCounting(() => Promise.reject(new Error("reCAPTCHA blocked")));
        await ai.start();
        const outcome = await ai.inference.run({
            task: AiTask.TRANSLATE,
            vars: { caption: new PublicText("दाल तड़का बनाने का आसान तरीका") },
            fallback: () => ({ sourceLanguage: "hi", englishText: "", notes: null }),
        });
        expect(outcome.status).toBe("model");
        expect(outcome.event.engine).toBe("NANO");
        expect(runtime.requests).toHaveLength(1);
        expect(network).not.toHaveBeenCalled();
    });

    test("if it can't start and there's no device model, the rules answer", async () => {
        const ai = aiCounting(() => Promise.reject(new Error("reCAPTCHA blocked")));
        await ai.start();
        const outcome = await ai.inference.run(caption());
        expect(outcome.status).toBe("rules");
        expect(network).not.toHaveBeenCalled();
    });

    test("a failed start is retried on the next request", async () => {
        const activate = vi
            .fn<CloudStartup["activateAppCheck"]>()
            .mockRejectedValueOnce(new Error("offline"))
            .mockResolvedValue(undefined);
        const ai = aiCounting(activate);
        await ai.start();
        expect((await ai.inference.run(caption())).status).toBe("rules");
        expect((await ai.inference.run(caption())).status).toBe("model");
        expect(activate).toHaveBeenCalledTimes(2);
    });
});

describe("Chrome's own model download", () => {
    function downloadableModel(): { downloaded: () => boolean; provider: LanguageModelProvider } {
        let done = false;
        const provider: LanguageModelProvider = {
            availability: () => Promise.resolve(done ? "available" : "downloadable"),
            create: (options = {}) => {
                const { monitor } = options as {
                    monitor?: (target: {
                        addEventListener: (type: string, listener: (event: { loaded: number }) => void) => void;
                    }) => void;
                };
                monitor?.({
                    addEventListener: (_type, listener) => {
                        listener({ loaded: 0.5 });
                        listener({ loaded: 1 });
                    },
                });
                done = true;
                return Promise.resolve({
                    prompt: () => Promise.resolve("ok"),
                    promptStreaming: () => new ReadableStream<string>(),
                    measureInputUsage: () => Promise.resolve(0),
                    destroy: () => undefined,
                });
            },
        };
        return { downloaded: () => done, provider };
    }

    test("goes through the SDK, reports progress, and leaves Nano ready", async () => {
        const { provider, downloaded } = downloadableModel();
        (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = provider;
        const ai = aiWith();
        await ai.start();
        expect(ai.status.engines.builtIn).toBe("downloadable");
        expect(ai.status.engines.active).toBeNull();
        const seen: (number | null)[] = [];
        ai.subscribe(() => seen.push(ai.status.builtInProgress));
        await ai.downloadBuiltInModel();
        expect(downloaded()).toBe(true);
        expect(seen).toContain(0.5);
        expect(ai.status.builtInProgress).toBeNull();
        expect(ai.status.engines.builtIn).toBe("available");
        expect(ai.status.engines.active).toBe("NANO");
        expect(network).not.toHaveBeenCalled();
    });

    test("is on the record, and entering Sealed mode stops it", async () => {
        const services: unknown[] = [];
        let signal: AbortSignal | undefined;
        (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = {
            availability: () => Promise.resolve("downloadable"),
            create: (options = {}) => {
                signal = options.signal;
                return new Promise((_resolve, reject) => {
                    options.signal?.addEventListener("abort", () => {
                        reject(new DOMException("stopped", "AbortError"));
                    });
                });
            },
        };
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            onService: (request) => {
                services.push(request);
            },
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: startup,
        });
        await ai.start();
        const downloading = ai.downloadBuiltInModel();
        await vi.waitFor(() => {
            expect(signal).toBeDefined();
        });
        expect(services).toMatchObject([{ purpose: "chrome-model" }]);
        await ai.setMode(PrivacyMode.SEALED);
        expect(signal?.aborted).toBe(true);
        await expect(downloading).rejects.toBeDefined();
        expect(ai.status.builtInProgress).toBeNull();
    });

    test("Sealed mode refuses it", async () => {
        const { provider, downloaded } = downloadableModel();
        (globalThis as { LanguageModel?: LanguageModelProvider }).LanguageModel = provider;
        const ai = aiWith({ mode: PrivacyMode.SEALED });
        await ai.start();
        await expect(ai.downloadBuiltInModel()).rejects.toBeInstanceOf(EgressBlockedError);
        expect(downloaded()).toBe(false);
    });

    test("with no built-in model it fails plainly and leaves no progress behind", async () => {
        const ai = aiWith();
        await ai.start();
        await expect(ai.downloadBuiltInModel()).rejects.toBeInstanceOf(OnDeviceUnavailableError);
        expect(ai.status.builtInProgress).toBeNull();
    });
});

describe("other services", () => {
    test("each request to a service that isn't the AI endpoint is on the record, with no payload", async () => {
        const services: unknown[] = [];
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            onService: (request) => {
                services.push(request);
            },
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: startup,
        });
        await ai.start();
        await fetch("https://firebaseremoteconfig.googleapis.com/v1/projects/p/namespaces/firebase:fetch", {
            method: "POST",
            body: "{}",
        });
        await fetch("https://huggingface.co/some/model");
        expect(services).toMatchObject([
            { host: "firebaseremoteconfig.googleapis.com", purpose: "remote-config" },
            { host: "huggingface.co", purpose: "model-download" },
        ]);
        expect(JSON.stringify(services)).not.toContain("payload");
    });

    test("a request to the AI endpoint isn't double-counted as a service", async () => {
        const services: unknown[] = [];
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            onService: (request) => {
                services.push(request);
            },
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: startup,
        });
        await ai.start();
        await ai.inference.run(caption());
        expect(network).toHaveBeenCalledTimes(1);
        expect(services).toEqual([]);
    });

    test("loading reCAPTCHA is on the record, once", async () => {
        const services: unknown[] = [];
        const ai = new MuninAi({
            env: {
                VITE_FIREBASE_API_KEY: "test-key",
                VITE_FIREBASE_APP_ID: "1:1:web:1",
                VITE_FIREBASE_PROJECT_ID: "test-project",
                VITE_FIREBASE_RECAPTCHA_SITE_KEY: "site-key",
            },
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            onService: (request) => {
                services.push(request);
            },
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: startup,
        });
        await ai.start();
        await ai.inference.run(caption());
        await ai.inference.run(caption());
        expect(services).toMatchObject([{ host: "www.google.com", purpose: "app-check" }]);
    });

    test("reports which App Check path this build has", () => {
        expect(aiWith().status.appCheck).toBe("debug");
        expect(aiWith({ env: {} }).status.appCheck).toBeNull();
    });
});

describe("cloud status", () => {
    test("reports offline", async () => {
        vi.stubGlobal("navigator", { onLine: false });
        const ai = aiWith();
        await ai.start();
        expect(ai.status.cloud.kind).toBe("offline");
    });

    test("reports a project with no App Check path", async () => {
        const ai = aiWith({ env: { ...CLOUD_ENV, VITE_FIREBASE_APPCHECK_DEBUG_TOKEN: "" } });
        await ai.start();
        expect(ai.status.cloud.kind).toBe("no-app-check");
    });

    test("uses Remote Config's values when they arrive", async () => {
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.BALANCED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: {
                activateAppCheck: () => Promise.resolve(),
                fetchRemoteValues: () =>
                    Promise.resolve({
                        cloudModel: "gemini-next",
                        chatModel: "gemini-next-chat",
                        cloudEnabled: false,
                        nanoEnabled: true,
                        dailyBudget: 10,
                        nanoInputTokenBudget: 1000,
                        gemmaInputTokenBudget: 1000,
                        promptSet: 2,
                    }),
            },
        });
        await ai.start();
        expect(ai.status.remote.cloudModel).toBe("gemini-next");
        expect(ai.status.cloud.kind).toBe("switched-off");
    });

    test("doesn't fetch Remote Config in Sealed mode", async () => {
        const fetchRemoteValues = vi.fn(() => Promise.reject(new Error("should not run")));
        const ai = new MuninAi({
            env: CLOUD_ENV,
            scope: globalThis,
            mode: PrivacyMode.SEALED,
            budgetStore: memoryStore(),
            onEvent: () => undefined,
            gemmaRuntime: new FakeGemmaRuntime(),
            cloudStartup: { activateAppCheck: () => Promise.resolve(), fetchRemoteValues },
        });
        await ai.start();
        expect(fetchRemoteValues).not.toHaveBeenCalled();
    });
});
