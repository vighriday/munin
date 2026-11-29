import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { describe, expect, test, vi } from "vitest";
import {
    CachedRuntimeFiles,
    chooseRuntimeVariant,
    createGemmaLanguageModel,
    GEMMA_E2B_WEB,
    GemmaBridge,
    GemmaLoadError,
    GemmaStore,
    GemmaStoreError,
    probeWebGpu,
    RUNTIME_CACHE,
    RUNTIME_PATH,
    RUNTIME_VARIANTS,
    type GemmaManifest,
    type GemmaProgress,
    type LanguageModelProvider,
    type LanguageModelScope,
    type RuntimeFiles,
} from "../src/index.ts";
import { fakeRuntimeFiles, FakeGemmaRuntime, MemoryCaches, MemoryDirectory } from "./helpers.ts";

const CHUNK = 1024;

function manifestFor(data: Uint8Array): GemmaManifest {
    return {
        url: "https://models.test/gemma.litertlm",
        sizeBytes: data.length,
        sha256: createHash("sha256").update(data).digest("hex"),
    };
}

function streamOf(data: Uint8Array, pieceBytes = 300): ReadableStream<Uint8Array> {
    let at = 0;
    return new ReadableStream({
        pull(controller) {
            if (at >= data.length) {
                controller.close();
                return;
            }
            controller.enqueue(data.slice(at, at + pieceBytes));
            at += pieceBytes;
        },
    });
}

/** A server with the whole file that honours Range requests. */
function server(data: Uint8Array) {
    return vi.fn<typeof fetch>((_url, init) => {
        const range = new Headers(init?.headers).get("Range");
        if (range === null) return Promise.resolve(new Response(streamOf(data), { status: 200 }));
        const start = Number(/bytes=(\d+)-/.exec(range)?.[1]);
        return Promise.resolve(
            new Response(streamOf(data.slice(start)), {
                status: 206,
                headers: {
                    "Content-Range": `bytes ${String(start)}-${String(data.length - 1)}/${String(data.length)}`,
                },
            }),
        );
    });
}

function storeWith(data: Uint8Array, fetchFn: typeof fetch, root = new MemoryDirectory()) {
    const store = new GemmaStore({
        root: () => Promise.resolve(root),
        fetch: fetchFn,
        manifest: manifestFor(data),
        chunkBytes: CHUNK,
    });
    return { store, root };
}

async function bytesOf(blob: Blob): Promise<Uint8Array> {
    return new Uint8Array(await blob.arrayBuffer());
}

describe("the pinned Gemma model", () => {
    test("is the file the design names", () => {
        expect(GEMMA_E2B_WEB.sizeBytes).toBe(2_340_870_772);
        expect(GEMMA_E2B_WEB.sha256).toBe("d3cfec6ae2e027a994e51366d44dbf522ec7531a4a35fbbfcd3e9cc9b927afc1");
        expect(GEMMA_E2B_WEB.url).toMatch(/\/resolve\/[0-9a-f]{40}\/gemma-4-E2B-it-gpu\.litertlm$/);
    });
});

describe("GemmaStore", () => {
    test("starts absent", async () => {
        const { store } = storeWith(randomBytes(10), vi.fn());
        expect(await store.status()).toBe("absent");
    });

    test("downloads, verifies and reads the model back byte for byte", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 3 + 217));
        const { store } = storeWith(data, server(data));
        const progress: GemmaProgress[] = [];
        await store.download((p) => progress.push(p));
        expect(await store.status()).toBe("ready");
        expect(await bytesOf(await store.open())).toEqual(data);
        expect(progress.at(-1)).toEqual({ phase: "verifying", loaded: data.length, total: data.length });
    });

    test("handles a file that is an exact number of chunks", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 2));
        const { store } = storeWith(data, server(data));
        await store.download(() => undefined);
        expect(await bytesOf(await store.open())).toEqual(data);
    });

    test("refuses a file with the wrong checksum and keeps nothing of it", async () => {
        const data = new Uint8Array(randomBytes(CHUNK + 5));
        const tampered = data.slice();
        tampered[CHUNK] = (tampered[CHUNK]! + 1) % 256;
        const { store } = storeWith(data, server(tampered));
        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "integrity" });
        expect(await store.status()).toBe("absent");
        await expect(store.open()).rejects.toBeInstanceOf(GemmaStoreError);
    });

    test("refuses a download longer than the model", async () => {
        const data = new Uint8Array(randomBytes(CHUNK));
        const longer = new Uint8Array(randomBytes(CHUNK + 1));
        const { store } = storeWith(data, server(longer));
        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "integrity" });
    });

    test("resumes from the last whole chunk after a dropped connection", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 4 + 100));
        const root = new MemoryDirectory();
        const cut = CHUNK * 2 + 500;
        let first = true;
        const real = server(data);
        const flaky = vi.fn<typeof fetch>((url, init) => {
            if (!first) return real(url, init);
            first = false;
            let at = 0;
            const body = new ReadableStream<Uint8Array>({
                pull(controller) {
                    if (at >= cut) {
                        controller.error(new TypeError("connection reset"));
                        return;
                    }
                    controller.enqueue(data.slice(at, at + 250));
                    at += 250;
                },
            });
            return Promise.resolve(new Response(body, { status: 200 }));
        });
        const { store } = storeWith(data, flaky, root);

        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "network" });
        expect(await store.status()).toBe("partial");

        await store.download(() => undefined);
        expect(new Headers(flaky.mock.calls[1]?.[1]?.headers).get("Range")).toBe(`bytes=${String(CHUNK * 2)}-`);
        expect(await store.status()).toBe("ready");
        expect(await bytesOf(await store.open())).toEqual(data);
    });

    test("starts over when the server ignores the range", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 3));
        const root = new MemoryDirectory();
        const first = storeWith(data, server(data), root);
        await first.store.download(() => undefined);
        const directory = root.directories.get("munin-gemma-4-e2b")!;
        directory.files.delete("verified.json");
        directory.files.delete("chunk-00002");

        const noRanges = vi.fn<typeof fetch>(() => Promise.resolve(new Response(streamOf(data), { status: 200 })));
        const { store } = storeWith(data, noRanges, root);
        await store.download(() => undefined);
        expect(await bytesOf(await store.open())).toEqual(data);
    });

    test("a tampered chunk from an earlier run is caught on resume", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 2 + 10));
        const root = new MemoryDirectory();
        const first = storeWith(data, server(data), root);
        await first.store.download(() => undefined);
        const directory = root.directories.get("munin-gemma-4-e2b")!;
        directory.files.delete("verified.json");
        directory.files.set("chunk-00000", new Blob([new Uint8Array(CHUNK)]));

        const { store } = storeWith(data, server(data), root);
        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "integrity" });
        expect(await store.status()).toBe("absent");
    });

    test("stops before downloading when storage is short", async () => {
        const data = new Uint8Array(randomBytes(CHUNK));
        const fetchFn = server(data);
        const store = new GemmaStore({
            root: () => Promise.resolve(new MemoryDirectory()),
            fetch: fetchFn,
            manifest: manifestFor(data),
            storage: { estimate: () => Promise.resolve({ quota: 1000, usage: 900 }) },
        });
        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "storage" });
        expect(fetchFn).not.toHaveBeenCalled();
    });

    test("a failed response is a network error", async () => {
        const data = new Uint8Array(randomBytes(CHUNK));
        const { store } = storeWith(
            data,
            vi.fn(() => Promise.resolve(new Response("nope", { status: 503 }))),
        );
        await expect(store.download(() => undefined)).rejects.toMatchObject({ kind: "network" });
    });

    test("remove deletes everything", async () => {
        const data = new Uint8Array(randomBytes(CHUNK + 1));
        const { store } = storeWith(data, server(data));
        await store.download(() => undefined);
        await store.remove();
        expect(await store.status()).toBe("absent");
        await store.remove();
    });
});

describe("the Gemma LanguageModel", () => {
    test("reports available and answers a prompt through the runtime", async () => {
        const runtime = new FakeGemmaRuntime("the answer");
        const model = createGemmaLanguageModel(runtime);
        expect(await model.availability()).toBe("available");
        const session = await model.create({
            initialPrompts: [{ role: "system", content: [{ type: "text", value: "Be brief." }] }],
            muninGemma: { maxOutputTokens: 64, temperature: 0 },
        });
        const reply = await session.prompt([{ role: "user", content: [{ type: "text", value: "Hello" }] }]);
        expect(reply).toBe("the answer");
        expect(runtime.requests[0]).toMatchObject({
            system: "Be brief.",
            history: [],
            input: "Hello",
            maxOutputTokens: 64,
            temperature: 0,
        });
    });

    test("carries earlier turns as history", async () => {
        const runtime = new FakeGemmaRuntime();
        const session = await createGemmaLanguageModel(runtime).create();
        await session.prompt([
            { role: "user", content: "first" },
            { role: "assistant", content: "reply" },
            { role: "user", content: "second" },
        ]);
        expect(runtime.requests[0]).toMatchObject({
            history: [
                { role: "user", text: "first" },
                { role: "assistant", text: "reply" },
            ],
            input: "second",
        });
    });

    test("puts a response constraint in the prompt", async () => {
        const runtime = new FakeGemmaRuntime("{}");
        const session = await createGemmaLanguageModel(runtime).create();
        await session.prompt("Hello", { responseConstraint: { type: "object" } });
        expect(runtime.requests[0]?.input).toContain('{"type":"object"}');
        expect(runtime.requests[0]?.input).toMatch(/only a JSON value/);
    });

    test("streams text as a ReadableStream of strings", async () => {
        const runtime = new FakeGemmaRuntime("one two three");
        const session = await createGemmaLanguageModel(runtime).create();
        const chunks: string[] = [];
        for await (const chunk of session.promptStreaming("Hello")) chunks.push(chunk);
        expect(chunks.join("")).toBe("one two three");
        expect(chunks.length).toBeGreaterThan(1);
    });

    test("rejects images, which this engine doesn't take", async () => {
        const session = await createGemmaLanguageModel(new FakeGemmaRuntime()).create();
        await expect(
            session.prompt([{ role: "user", content: [{ type: "image", value: new Uint8Array(1) }] }]),
        ).rejects.toMatchObject({ name: "NotSupportedError" });
    });

    test("a destroyed session can't be used", async () => {
        const session = await createGemmaLanguageModel(new FakeGemmaRuntime()).create();
        session.destroy();
        await expect(session.prompt("Hello")).rejects.toMatchObject({ name: "InvalidStateError" });
    });

    test("an already aborted create rejects", async () => {
        const controller = new AbortController();
        controller.abort(new Error("stop"));
        await expect(
            createGemmaLanguageModel(new FakeGemmaRuntime()).create({ signal: controller.signal }),
        ).rejects.toThrow("stop");
    });
});

function chromeModel(availability: "available" | "downloadable" | "downloading" | "unavailable") {
    return {
        availability: vi.fn(() => Promise.resolve(availability)),
        create: vi.fn(() => Promise.reject(new Error("not used"))),
    } satisfies LanguageModelProvider;
}

function bridgeWith(options: {
    builtIn?: LanguageModelProvider;
    webGpu?: boolean;
    data?: Uint8Array;
    root?: MemoryDirectory;
    runtime?: FakeGemmaRuntime;
    runtimeFiles?: RuntimeFiles;
}) {
    const data = options.data ?? new Uint8Array(randomBytes(CHUNK + 3));
    const scope: LanguageModelScope = options.builtIn === undefined ? {} : { LanguageModel: options.builtIn };
    const runtime = options.runtime ?? new FakeGemmaRuntime();
    const fetchFn = server(data);
    const { store } = storeWith(data, fetchFn, options.root);
    const bridge = new GemmaBridge({
        scope,
        store,
        runtime,
        runtimeFiles: options.runtimeFiles ?? fakeRuntimeFiles(),
        hasWebGpu: () => Promise.resolve(options.webGpu ?? true),
    });
    return { bridge, scope, runtime, store, fetchFn, data };
}

const CONSENT = { acceptedDownloadBytes: Number.MAX_SAFE_INTEGER };

describe("GemmaBridge", () => {
    test.for(["available", "downloadable", "downloading"] as const)(
        "leaves Chrome's model in place when it reports %s",
        async (availability) => {
            const builtIn = chromeModel(availability);
            const { bridge, scope } = bridgeWith({ builtIn });
            const snapshot = await bridge.refresh();
            expect(scope.LanguageModel).toBe(builtIn);
            expect(snapshot.builtIn).toBe(availability);
            expect(snapshot.gemma).toBe("not-needed");
            expect(snapshot.active).toBe(availability === "available" ? "NANO" : null);
        },
    );

    test("treats Chrome's model as unavailable, and hides it, when it never answers", async () => {
        vi.useFakeTimers();
        try {
            const builtIn = {
                ...chromeModel("available"),
                availability: vi.fn(() => new Promise<never>(() => undefined)),
            };
            const { bridge, scope } = bridgeWith({ builtIn });
            const pending = bridge.refresh();
            await vi.advanceTimersByTimeAsync(3000);
            const snapshot = await pending;
            expect(snapshot.builtIn).toBe("unavailable");
            expect(snapshot.active).toBeNull();
            expect(scope.LanguageModel).toBeUndefined();
        } finally {
            vi.useRealTimers();
        }
    });

    test("doesn't wake the GPU when Chrome's model already serves", async () => {
        const hasWebGpu = vi.fn(() => Promise.resolve(true));
        const { store } = storeWith(new Uint8Array(4), vi.fn());
        const bridge = new GemmaBridge({
            scope: { LanguageModel: chromeModel("available") },
            store,
            runtime: new FakeGemmaRuntime(),
            runtimeFiles: fakeRuntimeFiles(),
            hasWebGpu,
        });
        await bridge.refresh();
        expect(hasWebGpu).not.toHaveBeenCalled();
    });

    test("says Gemma can't run without WebGPU", async () => {
        const { bridge, scope } = bridgeWith({ webGpu: false });
        expect((await bridge.refresh()).gemma).toBe("unsupported");
        expect(scope.LanguageModel).toBeUndefined();
    });

    test("does nothing until the user consents", async () => {
        const { bridge, scope, fetchFn } = bridgeWith({});
        const snapshot = await bridge.refresh();
        expect(snapshot.gemma).toBe("absent");
        expect(snapshot.active).toBeNull();
        expect(scope.LanguageModel).toBeUndefined();
        expect(fetchFn).not.toHaveBeenCalled();
    });

    test("refuses a consent smaller than the download", async () => {
        const { bridge, fetchFn } = bridgeWith({});
        await expect(bridge.installWithConsent({ acceptedDownloadBytes: 1 })).rejects.toThrow(RangeError);
        expect(fetchFn).not.toHaveBeenCalled();
    });

    test("with consent, downloads, loads and installs Gemma as LanguageModel", async () => {
        const { bridge, scope, runtime } = bridgeWith({});
        const phases: string[] = [];
        bridge.subscribe((snapshot) => phases.push(snapshot.gemma));
        await bridge.refresh();
        await bridge.installWithConsent(CONSENT);
        expect(runtime.prepared).toBe(1);
        expect(bridge.snapshot.gemma).toBe("ready");
        expect(bridge.snapshot.active).toBe("GEMMA");
        expect(await scope.LanguageModel?.availability()).toBe("available");
        expect(phases).toContain("downloading");
        expect(phases).toContain("preparing");
    });

    test("replaces a Chrome model that reports unavailable, and puts it back on removal", async () => {
        const builtIn = chromeModel("unavailable");
        const { bridge, scope } = bridgeWith({ builtIn });
        await bridge.refresh();
        await bridge.installWithConsent(CONSENT);
        expect(scope.LanguageModel).not.toBe(builtIn);

        await bridge.remove();
        expect(scope.LanguageModel).toBe(builtIn);
        expect(bridge.snapshot.gemma).toBe("absent");
        expect(bridge.snapshot.active).toBeNull();
    });

    test("removing Gemma leaves no LanguageModel behind where there was none", async () => {
        const { bridge, scope, runtime } = bridgeWith({});
        await bridge.refresh();
        await bridge.installWithConsent(CONSENT);
        await bridge.remove();
        expect("LanguageModel" in scope).toBe(false);
        expect(runtime.disposed).toBe(1);
    });

    test("a model verified on an earlier visit is installed at start with no download", async () => {
        const root = new MemoryDirectory();
        const data = new Uint8Array(randomBytes(CHUNK + 3));
        const first = bridgeWith({ root, data });
        await first.bridge.refresh();
        await first.bridge.installWithConsent(CONSENT);

        const second = bridgeWith({ root, data });
        const snapshot = await second.bridge.refresh();
        expect(snapshot.gemma).toBe("ready");
        expect(snapshot.active).toBe("GEMMA");
        expect(second.fetchFn).not.toHaveBeenCalled();
    });

    test("uses Gemma when Remote Config has switched the built-in model off", async () => {
        const root = new MemoryDirectory();
        const data = new Uint8Array(randomBytes(CHUNK + 3));
        const setup = bridgeWith({ root, data });
        await setup.bridge.refresh();
        await setup.bridge.installWithConsent(CONSENT);

        const builtIn = chromeModel("available");
        const { bridge, scope } = bridgeWith({ root, data, builtIn });
        const snapshot = await bridge.refresh(false);
        expect(snapshot.active).toBe("GEMMA");
        expect(scope.LanguageModel).not.toBe(builtIn);
    });

    test("hides the built-in model when Remote Config switches it off and no Gemma exists", async () => {
        const builtIn = chromeModel("available");
        const { bridge, scope } = bridgeWith({ builtIn });
        const off = await bridge.refresh(false);
        expect(off.active).toBeNull();
        expect("LanguageModel" in scope).toBe(false);

        const on = await bridge.refresh(true);
        expect(on.active).toBe("NANO");
        expect(scope.LanguageModel).toBe(builtIn);
    });

    test("reports a model that won't load, and doesn't install it", async () => {
        const runtime = new FakeGemmaRuntime();
        runtime.failPrepare = true;
        const { bridge, scope } = bridgeWith({ runtime });
        await bridge.refresh();
        await expect(bridge.installWithConsent(CONSENT)).rejects.toThrow("no GPU");
        expect(bridge.snapshot.gemma).toBe("failed");
        expect(bridge.snapshot.gemmaError).toContain("no GPU");
        expect(scope.LanguageModel).toBeUndefined();
        await bridge.refresh();
        expect(bridge.snapshot.gemma).toBe("failed");
    });

    test("cancelling keeps the download's progress for a resume", async () => {
        const data = new Uint8Array(randomBytes(CHUNK * 3));
        const root = new MemoryDirectory();
        let release: (() => void) | undefined;
        const gate = new Promise<void>((resolve) => {
            release = resolve;
        });
        const slow = vi.fn<typeof fetch>((_url, init) => {
            let at = 0;
            const body = new ReadableStream<Uint8Array>({
                async pull(controller) {
                    if (at >= CHUNK * 2) {
                        release?.();
                        await new Promise((_resolve, reject) => {
                            init?.signal?.addEventListener("abort", () => {
                                reject(new DOMException("aborted", "AbortError"));
                            });
                        });
                    }
                    controller.enqueue(data.slice(at, at + 256));
                    at += 256;
                },
            });
            return Promise.resolve(new Response(body, { status: 200 }));
        });
        const { store } = storeWith(data, slow, root);
        const bridge = new GemmaBridge({
            scope: {},
            store,
            runtime: new FakeGemmaRuntime(),
            runtimeFiles: fakeRuntimeFiles(),
            hasWebGpu: () => Promise.resolve(true),
        });
        await bridge.refresh();
        const install = bridge.installWithConsent(CONSENT);
        await gate;
        bridge.cancelDownload();
        await install;
        expect(bridge.snapshot.gemma).toBe("partial");
        expect(await store.status()).toBe("partial");
    });

    test("the consent has to cover the runtime as well as the model", async () => {
        const data = new Uint8Array(randomBytes(CHUNK));
        const { bridge, fetchFn } = bridgeWith({ data, runtimeFiles: fakeRuntimeFiles({ downloadBytes: 500 }) });
        await bridge.refresh();
        expect(bridge.downloadBytes).toBe(data.length + 500);
        await expect(bridge.installWithConsent({ acceptedDownloadBytes: data.length })).rejects.toThrow(RangeError);
        expect(fetchFn).not.toHaveBeenCalled();
    });

    test("installs the runtime with the model and removes it with the model", async () => {
        const install = vi.fn(() => Promise.resolve());
        const remove = vi.fn(() => Promise.resolve());
        const { bridge } = bridgeWith({ runtimeFiles: fakeRuntimeFiles({ install, remove }) });
        await bridge.refresh();
        await bridge.installWithConsent(CONSENT);
        expect(install).toHaveBeenCalledTimes(1);
        await bridge.remove();
        expect(remove).toHaveBeenCalledTimes(1);
    });

    test("an engine that can't load stops being reported as running", async () => {
        const root = new MemoryDirectory();
        const data = new Uint8Array(randomBytes(CHUNK + 3));
        const setup = bridgeWith({ root, data });
        await setup.bridge.refresh();
        await setup.bridge.installWithConsent(CONSENT);

        const runtime = new FakeGemmaRuntime(new GemmaLoadError("the Gemma runtime isn't on this device"));
        const { bridge, scope } = bridgeWith({ root, data, runtime });
        expect((await bridge.refresh()).active).toBe("GEMMA");
        const session = await scope.LanguageModel?.create();
        await expect(session?.prompt("Hello")).rejects.toBeInstanceOf(GemmaLoadError);
        expect(bridge.snapshot.gemma).toBe("failed");
        expect(bridge.snapshot.active).toBeNull();
        expect(bridge.snapshot.gemmaError).toContain("runtime");
        expect(scope.LanguageModel).toBeUndefined();
        expect((await bridge.refresh()).gemma).toBe("failed");
    });

    test("one failed answer doesn't take the engine down", async () => {
        const root = new MemoryDirectory();
        const data = new Uint8Array(randomBytes(CHUNK + 3));
        const setup = bridgeWith({ root, data });
        await setup.bridge.refresh();
        await setup.bridge.installWithConsent(CONSENT);

        const runtime = new FakeGemmaRuntime(new Error("one bad answer"));
        const { bridge, scope } = bridgeWith({ root, data, runtime });
        await bridge.refresh();
        const session = await scope.LanguageModel?.create();
        await expect(session?.prompt("Hello")).rejects.toThrow("one bad answer");
        expect(bridge.snapshot.gemma).toBe("ready");
    });

    test("probeWebGpu needs a real adapter", async () => {
        expect(await probeWebGpu({})).toBe(false);
        expect(await probeWebGpu({ gpu: { requestAdapter: () => Promise.resolve(null) } })).toBe(false);
        expect(await probeWebGpu({ gpu: { requestAdapter: () => Promise.resolve({}) } })).toBe(true);
        expect(await probeWebGpu({ gpu: { requestAdapter: () => Promise.reject(new Error("x")) } })).toBe(false);
    });
});

describe("the LiteRT-LM runtime files", () => {
    const features = { relaxedSimd: true, jspi: true };
    const wasmDirectory = new URL("../../../node_modules/@litert-lm/core/wasm/", import.meta.url);

    /** A CDN that serves the real files from the installed package. */
    function cdn() {
        return vi.fn<typeof fetch>((url) => {
            const name = (url as string).split("/").at(-1) ?? "";
            return Promise.resolve(new Response(readFileSync(new URL(name, wasmDirectory))));
        });
    }

    test("the pins match the package in the lockfile", () => {
        for (const { script, wasm } of Object.values(RUNTIME_VARIANTS)) {
            for (const file of [script, wasm]) {
                const bytes = readFileSync(new URL(file.name, wasmDirectory));
                expect(bytes.length, file.name).toBe(file.bytes);
                expect(createHash("sha256").update(bytes).digest("hex"), file.name).toBe(file.sha256);
            }
        }
    });

    test("picks the build the library would", () => {
        expect(chooseRuntimeVariant({ relaxedSimd: true, jspi: true }).script.name).toBe("litertlm_wasm_internal.js");
        expect(chooseRuntimeVariant({ relaxedSimd: true, jspi: false }).script.name).toBe(
            "litertlm_wasm_asyncify_internal.js",
        );
        expect(chooseRuntimeVariant({ relaxedSimd: false, jspi: true }).script.name).toBe(
            "litertlm_wasm_compat_internal.js",
        );
        expect(chooseRuntimeVariant({ relaxedSimd: false, jspi: false }).script.name).toBe(
            "litertlm_wasm_compat_asyncify_internal.js",
        );
    });

    test("stores verified files under this origin and loads from there", async () => {
        const caches = new MemoryCaches();
        const fetchFn = cdn();
        const files = new CachedRuntimeFiles({ caches, fetch: fetchFn, features: () => features });
        expect(await files.isInstalled()).toBe(false);
        await files.install();
        expect(await files.isInstalled()).toBe(true);
        expect(fetchFn).toHaveBeenCalledTimes(2);
        expect(files.scriptUrl()).toBe(`${RUNTIME_PATH}litertlm_wasm_internal.js`);
        const stored = caches.stores.get(RUNTIME_CACHE)?.get(`${RUNTIME_PATH}litertlm_wasm_internal.wasm`);
        expect(stored?.headers.get("Content-Type")).toBe("application/wasm");
        await files.install();
        expect(fetchFn).toHaveBeenCalledTimes(2);
        await files.remove();
        expect(await files.isInstalled()).toBe(false);
    });

    test("refuses a file that doesn't match its pin", async () => {
        const caches = new MemoryCaches();
        const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response("tampered")));
        const files = new CachedRuntimeFiles({ caches, fetch: fetchFn, features: () => features });
        await expect(files.install()).rejects.toMatchObject({ kind: "integrity" });
        expect(await files.isInstalled()).toBe(false);
    });

    test("a failed response is a network error", async () => {
        const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response("", { status: 503 })));
        const files = new CachedRuntimeFiles({ caches: new MemoryCaches(), fetch: fetchFn, features: () => features });
        await expect(files.install()).rejects.toMatchObject({ kind: "network" });
    });

    test("a browser with no Cache Storage can't install it", async () => {
        const files = new CachedRuntimeFiles({ caches: undefined, fetch: cdn(), features: () => features });
        expect(await files.isInstalled()).toBe(false);
        await expect(files.install()).rejects.toMatchObject({ kind: "storage" });
    });
});
