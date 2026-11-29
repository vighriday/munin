// The web bridge from design section 5.10. If Chrome's built-in model exists, it stays. Otherwise, on a WebGPU machine
// and only after the user agrees to the 2.3 GB download, a Gemma 4 `LanguageModel` is installed in its place, so
// Firebase AI Logic's on-device path runs Gemma with no other change.

import { GemmaLoadError, GemmaStoreError } from "./gemma-errors.ts";
import { createGemmaLanguageModel } from "./gemma-language-model.ts";
import type { GemmaRequest, GemmaRuntime } from "./gemma-runtime.ts";
import type { GemmaProgress, GemmaStore } from "./gemma-store.ts";
import type { Availability, LanguageModelProvider, LanguageModelScope } from "./language-model.ts";
import type { RuntimeFiles } from "./runtime-files.ts";

export type BuiltInStatus = Availability | "absent";

export type GemmaPhase =
    | "not-packaged" // this build doesn't carry Gemma
    | "unsupported" // no WebGPU on this machine
    | "not-needed" // Chrome's built-in model serves this browser
    | "absent"
    | "partial"
    | "downloading"
    | "preparing"
    | "ready"
    | "failed";

export interface EngineSnapshot {
    readonly builtIn: BuiltInStatus;
    readonly webGpu: boolean;
    readonly gemma: GemmaPhase;
    /** Whether a verified model file is in origin storage, used or not. */
    readonly gemmaStored: boolean;
    readonly gemmaProgress: GemmaProgress | null;
    readonly gemmaError: string | null;
    /** Which engine the on-device path runs right now. */
    readonly active: "NANO" | "GEMMA" | null;
}

export const INITIAL_ENGINES: EngineSnapshot = Object.freeze({
    builtIn: "absent",
    webGpu: false,
    gemma: "absent",
    gemmaStored: false,
    gemmaProgress: null,
    gemmaError: null,
    active: null,
});

// Availability for plain text in English: what Munin asks of the built-in model.
const TEXT_ONLY = {
    expectedInputs: [{ type: "text", languages: ["en"] }],
    expectedOutputs: [{ type: "text", languages: ["en"] }],
};

/** What runs Gemma: the stored model, the runtime and the runtime's files. */
export interface GemmaParts {
    readonly store: GemmaStore;
    readonly runtime: GemmaRuntime;
    readonly runtimeFiles: RuntimeFiles;
}

/** The bridge's dependencies. A build that doesn't carry Gemma passes `null` for all three parts. */
export type GemmaBridgeDeps = {
    readonly scope: LanguageModelScope;
    readonly hasWebGpu: () => Promise<boolean>;
} & (GemmaParts | { readonly store: null; readonly runtime: null; readonly runtimeFiles: null });

/** Whether a real WebGPU adapter exists, which `navigator.gpu` alone doesn't prove. */
export async function probeWebGpu(navigatorLike: {
    readonly gpu?: { requestAdapter(): Promise<unknown> };
}): Promise<boolean> {
    try {
        return (await navigatorLike.gpu?.requestAdapter()) != null;
    } catch {
        return false;
    }
}

/** How long Chrome gets to say whether its built-in model is there. */
const BUILT_IN_CHECK_LIMIT_MS = 3000;

export class GemmaBridge {
    private readonly deps: GemmaBridgeDeps;
    private readonly parts: GemmaParts | null;
    private readonly builtInProvider: LanguageModelProvider | null;
    private readonly gemmaProvider: LanguageModelProvider | null;
    private readonly listeners = new Set<(snapshot: EngineSnapshot) => void>();
    private current: EngineSnapshot = INITIAL_ENGINES;
    private useBuiltIn = true;
    private download: AbortController | null = null;

    constructor(deps: GemmaBridgeDeps) {
        this.deps = deps;
        // Taken before anything installs over it.
        this.builtInProvider = deps.scope.LanguageModel ?? null;
        if (deps.store === null) {
            this.parts = null;
            this.gemmaProvider = null;
            return;
        }
        const { store, runtime, runtimeFiles } = deps;
        this.parts = { store, runtime, runtimeFiles };
        this.gemmaProvider = createGemmaLanguageModel({
            prepare: () => runtime.prepare(),
            generate: (request) =>
                runtime.generate(request).catch((error: unknown) => {
                    this.noteLoadFailure(error);
                    throw error;
                }),
            stream: (request) => this.watchedStream(runtime, request),
            dispose: () => runtime.dispose(),
        });
    }

    get snapshot(): EngineSnapshot {
        return this.current;
    }

    /** Everything the user agrees to download: the model and its runtime. */
    get downloadBytes(): number {
        return this.parts === null ? 0 : this.parts.store.sizeBytes + this.parts.runtimeFiles.downloadBytes;
    }

    private async *watchedStream(runtime: GemmaRuntime, request: GemmaRequest): AsyncIterable<string> {
        try {
            yield* runtime.stream(request);
        } catch (error) {
            this.noteLoadFailure(error);
            throw error;
        }
    }

    /** An engine that can't load is not running, so nothing may keep saying it is. */
    private noteLoadFailure(error: unknown): void {
        if (!(error instanceof GemmaLoadError)) return;
        this.place(this.fallbackProvider());
        const builtInActive = this.useBuiltIn && this.current.builtIn === "available";
        this.publish({
            ...this.current,
            gemma: "failed",
            gemmaError: error.message,
            active: builtInActive ? "NANO" : null,
        });
    }

    subscribe(listener: (snapshot: EngineSnapshot) => void): () => void {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    }

    /**
     * Reads every engine's state and puts the right `LanguageModel` in place. `useBuiltIn` is false when Remote Config
     * has switched Gemini Nano off; the built-in model is then hidden, so no SDK fallback can reach it either.
     */
    private builtInStalled = false;

    async refresh(useBuiltIn: boolean = this.useBuiltIn): Promise<EngineSnapshot> {
        this.useBuiltIn = useBuiltIn;
        if (this.parts === null) {
            const builtIn = await this.readBuiltIn();
            this.place(this.fallbackProvider());
            this.publish({
                ...INITIAL_ENGINES,
                builtIn,
                gemma: "not-packaged",
                active: useBuiltIn && builtIn === "available" ? "NANO" : null,
            });
            return this.current;
        }
        const [builtIn, stored] = await Promise.all([
            this.readBuiltIn(),
            // A browser that refuses origin storage (a private window, say) simply has no model.
            this.parts.store.status().catch(() => "absent" as const),
        ]);
        const builtInServes =
            useBuiltIn && (builtIn === "available" || builtIn === "downloadable" || builtIn === "downloading");
        // Asking for a GPU adapter wakes the GPU process, so it's done only when Gemma could be the answer.
        const webGpu = builtInServes ? this.current.webGpu : await this.deps.hasWebGpu();

        const busy = this.current.gemma === "downloading" || this.current.gemma === "preparing";
        let gemma: GemmaPhase;
        if (busy) gemma = this.current.gemma;
        else if (builtInServes) gemma = "not-needed";
        else if (!webGpu) gemma = "unsupported";
        else if (stored === "ready") gemma = this.current.gemma === "failed" ? "failed" : "ready";
        else gemma = stored;

        this.place(gemma === "ready" ? this.gemmaProvider : this.fallbackProvider());
        this.publish({
            builtIn,
            webGpu,
            gemma,
            gemmaStored: stored === "ready",
            gemmaProgress: busy ? this.current.gemmaProgress : null,
            gemmaError: gemma === "failed" ? this.current.gemmaError : null,
            active: gemma === "ready" ? "GEMMA" : useBuiltIn && builtIn === "available" ? "NANO" : null,
        });
        return this.current;
    }

    /**
     * Downloads, verifies and loads Gemma. The caller must have the user's explicit consent to the download, which is
     * why it takes one.
     */
    async installWithConsent(consent: { readonly acceptedDownloadBytes: number }): Promise<void> {
        if (this.parts === null) throw new GemmaStoreError("storage", "this build doesn't include the Gemma engine");
        const { store, runtime, runtimeFiles } = this.parts;
        if (consent.acceptedDownloadBytes < this.downloadBytes) {
            throw new RangeError("the user has not agreed to the size of this download");
        }
        if (this.download !== null) return;
        const snapshot = await this.refresh();
        if (snapshot.gemma === "not-needed" || snapshot.gemma === "unsupported") {
            throw new GemmaStoreError("storage", "this browser doesn't need or can't run the Gemma engine");
        }
        const controller = new AbortController();
        this.download = controller;
        this.publish({ ...this.current, gemma: "downloading", gemmaError: null });
        try {
            await store.download((gemmaProgress) => {
                this.publish({ ...this.current, gemmaProgress });
            }, controller.signal);
            await runtimeFiles.install(controller.signal);
            this.publish({ ...this.current, gemma: "preparing", gemmaProgress: null });
            await runtime.prepare();
            this.place(this.gemmaProvider);
            this.publish({ ...this.current, gemma: "ready", gemmaStored: true, active: "GEMMA" });
        } catch (error) {
            if (controller.signal.aborted) {
                this.publish({ ...this.current, gemma: "partial", gemmaProgress: null });
            } else {
                this.publish({
                    ...this.current,
                    gemma: "failed",
                    gemmaProgress: null,
                    gemmaError: describe(error),
                });
                throw error;
            }
        } finally {
            this.download = null;
        }
    }

    /** Stops a running download. What was already verified stays, so the next one resumes. */
    cancelDownload(): void {
        this.download?.abort();
    }

    /** Removes the model and its files and puts the browser's own `LanguageModel` back. */
    async remove(): Promise<void> {
        this.download?.abort();
        this.place(this.fallbackProvider());
        if (this.parts !== null) {
            await this.parts.runtime.dispose();
            await this.parts.store.remove();
            await this.parts.runtimeFiles.remove();
        }
        this.current = { ...this.current, gemma: "absent", gemmaProgress: null, gemmaError: null };
        await this.refresh();
    }

    /**
     * Chrome's answer, or "unavailable" if it gives none within BUILT_IN_CHECK_LIMIT_MS. A Chrome whose component
     * updates are switched off (some managed machines) can leave `availability()` pending forever; the model is then
     * hidden, so neither Munin nor the Firebase SDK waits on it.
     */
    private async readBuiltIn(): Promise<BuiltInStatus> {
        if (this.builtInProvider === null) return "absent";
        let timer: ReturnType<typeof setTimeout> | undefined;
        const limit = new Promise<"stalled">((resolve) => {
            timer = setTimeout(() => {
                resolve("stalled");
            }, BUILT_IN_CHECK_LIMIT_MS);
        });
        try {
            const status = await Promise.race([this.builtInProvider.availability(TEXT_ONLY), limit]);
            this.builtInStalled = status === "stalled";
            return status === "stalled" ? "unavailable" : status;
        } catch {
            return "unavailable";
        } finally {
            clearTimeout(timer);
        }
    }

    private fallbackProvider(): LanguageModelProvider | null {
        return this.useBuiltIn && !this.builtInStalled ? this.builtInProvider : null;
    }

    /** Makes `provider` the page's `LanguageModel`, the global the Firebase SDK reads. */
    private place(provider: LanguageModelProvider | null): void {
        const { scope } = this.deps;
        if ((scope.LanguageModel ?? null) === provider) return;
        if (provider === null) delete scope.LanguageModel;
        else Object.defineProperty(scope, "LanguageModel", { value: provider, configurable: true, writable: true });
    }

    private publish(snapshot: EngineSnapshot): void {
        this.current = snapshot;
        for (const listener of this.listeners) listener(snapshot);
    }
}

function describe(error: unknown): string {
    return error instanceof Error ? error.message : "the Gemma engine could not be set up";
}
