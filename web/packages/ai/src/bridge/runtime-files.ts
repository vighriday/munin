// The LiteRT-LM WebAssembly runtime, kept in this origin. The library would otherwise load it from a CDN with a script
// tag on every start, which no fetch guard can see and which would break Sealed mode. So it is downloaded once, with the
// model and with the same consent, checked against pinned hashes, and served to the page by the service worker.

import { Sha256 } from "../sha256.ts";
import { GemmaStoreError } from "./gemma-store.ts";

const LITERT_VERSION = "0.19.0";
const CDN = `https://cdn.jsdelivr.net/npm/@litert-lm/core@${LITERT_VERSION}/wasm/`;

/** The Cache Storage cache that holds the runtime. The service worker reads it. */
export const RUNTIME_CACHE = `munin-litert-${LITERT_VERSION}`;

/** The same-origin path the runtime is served from. */
export const RUNTIME_PATH = "/munin-runtime/";

interface RuntimeFile {
    readonly name: string;
    readonly bytes: number;
    readonly sha256: string;
}

interface RuntimeVariant {
    readonly script: RuntimeFile;
    readonly wasm: RuntimeFile;
}

function variant(base: string, scriptBytes: number, scriptHash: string, wasmBytes: number, wasmHash: string) {
    return {
        script: { name: `${base}.js`, bytes: scriptBytes, sha256: scriptHash },
        wasm: { name: `${base}.wasm`, bytes: wasmBytes, sha256: wasmHash },
    };
}

/** The four builds in `@litert-lm/core` 0.19.0, by the two WebAssembly features that choose between them. */
export const RUNTIME_VARIANTS = Object.freeze({
    relaxedSimdJspi: variant(
        "litertlm_wasm_internal",
        294_520,
        "8321869658bc057ea60efe5ec8434f04a7fc73f8c4a8bc5227b10e0b6cf01b60",
        23_955_905,
        "1ee8e196c237bf75713df477da6701ab8c55028577ce017eb13cbbae92cc10dd",
    ),
    relaxedSimd: variant(
        "litertlm_wasm_asyncify_internal",
        302_204,
        "79508e0605ca411a872d639161d08ad0d4daaa81aada4c0fd76ea22be4de22f8",
        37_022_610,
        "dfc011acd8be3443d86671738793868bcbd256ce14421e80c548c734b6f528bf",
    ),
    jspi: variant(
        "litertlm_wasm_compat_internal",
        294_760,
        "39319049578f30d0e6abaff32734e7c938179a6840a8dd4b0c2fc984ca70e433",
        23_773_537,
        "4e70ba9621c0e8b7096bc2866703d2206eaa799b9ace7a8fa787807653c13a4b",
    ),
    neither: variant(
        "litertlm_wasm_compat_asyncify_internal",
        302_415,
        "c075debf27d29ad9fcccef909dc65723b873028a9ceb6e5c5615930dfc694ea1",
        36_840_177,
        "a0ee5f45b4363dbd1ef46ff9fbf2240a0047ce7b574c9b4ffacad8aa876ffa0a",
    ),
});

export interface WasmFeatures {
    readonly relaxedSimd: boolean;
    readonly jspi: boolean;
}

// The library's own relaxed-SIMD probe, so this picks the build the library would.
const RELAXED_SIMD_PROBE = new Uint8Array([
    0, 97, 115, 109, 1, 0, 0, 0, 1, 5, 1, 96, 0, 1, 123, 3, 2, 1, 0, 10, 15, 1, 13, 0, 65, 1, 253, 15, 65, 2, 253, 15,
    253, 128, 2, 11,
]);

export function detectWasmFeatures(): WasmFeatures {
    return { relaxedSimd: WebAssembly.validate(RELAXED_SIMD_PROBE), jspi: "Suspending" in WebAssembly };
}

export function chooseRuntimeVariant(features: WasmFeatures): RuntimeVariant {
    if (features.relaxedSimd) return features.jspi ? RUNTIME_VARIANTS.relaxedSimdJspi : RUNTIME_VARIANTS.relaxedSimd;
    return features.jspi ? RUNTIME_VARIANTS.jspi : RUNTIME_VARIANTS.neither;
}

/** The parts of the Cache API the runtime needs. */
export interface RuntimeCache {
    match(request: string): Promise<Response | undefined>;
    put(request: string, response: Response): Promise<void>;
}

export interface RuntimeCacheStorage {
    open(name: string): Promise<RuntimeCache>;
    delete(name: string): Promise<boolean>;
}

/** Where the runtime is, whether it's there yet, and how to get it. */
export interface RuntimeFiles {
    /** How much the runtime adds to the download the user agrees to. */
    readonly downloadBytes: number;
    isInstalled(): Promise<boolean>;
    install(signal?: AbortSignal): Promise<void>;
    /** The same-origin URL of the loader script. It makes no request to anyone else. */
    scriptUrl(): string;
    remove(): Promise<void>;
}

export interface CachedRuntimeFilesDeps {
    readonly caches: RuntimeCacheStorage | undefined;
    readonly fetch: typeof globalThis.fetch;
    readonly features?: () => WasmFeatures;
}

export class CachedRuntimeFiles implements RuntimeFiles {
    private readonly deps: CachedRuntimeFilesDeps;
    private readonly variant: RuntimeVariant;

    constructor(deps: CachedRuntimeFilesDeps) {
        this.deps = deps;
        this.variant = chooseRuntimeVariant((deps.features ?? detectWasmFeatures)());
    }

    get downloadBytes(): number {
        return this.variant.script.bytes + this.variant.wasm.bytes;
    }

    scriptUrl(): string {
        return RUNTIME_PATH + this.variant.script.name;
    }

    async isInstalled(): Promise<boolean> {
        if (this.deps.caches === undefined) return false;
        const cache = await this.deps.caches.open(RUNTIME_CACHE);
        const found = await Promise.all(this.files().map((file) => cache.match(RUNTIME_PATH + file.name)));
        return found.every((response) => response !== undefined);
    }

    async install(signal?: AbortSignal): Promise<void> {
        if (this.deps.caches === undefined) {
            throw new GemmaStoreError("storage", "this browser can't store the Gemma runtime");
        }
        const cache = await this.deps.caches.open(RUNTIME_CACHE);
        for (const file of this.files()) {
            if ((await cache.match(RUNTIME_PATH + file.name)) !== undefined) continue;
            const bytes = await this.download(file, signal);
            const type = file.name.endsWith(".wasm") ? "application/wasm" : "text/javascript";
            await cache.put(RUNTIME_PATH + file.name, new Response(bytes, { headers: { "Content-Type": type } }));
        }
    }

    async remove(): Promise<void> {
        await this.deps.caches?.delete(RUNTIME_CACHE);
    }

    private files(): readonly RuntimeFile[] {
        return [this.variant.script, this.variant.wasm];
    }

    private async download(file: RuntimeFile, signal?: AbortSignal): Promise<Uint8Array<ArrayBuffer>> {
        let response: Response;
        try {
            response = await this.deps.fetch(CDN + file.name, signal === undefined ? {} : { signal });
        } catch (error) {
            if (signal?.aborted === true) throw error;
            throw new GemmaStoreError("network", "could not reach the Gemma runtime download");
        }
        if (!response.ok) {
            throw new GemmaStoreError("network", `the Gemma runtime download answered ${String(response.status)}`);
        }
        const bytes = new Uint8Array(await response.arrayBuffer());
        const hash = new Sha256();
        hash.update(bytes);
        if (bytes.length !== file.bytes || hash.digestHex() !== file.sha256) {
            throw new GemmaStoreError("integrity", "the downloaded runtime does not match its checksum");
        }
        return bytes;
    }
}
