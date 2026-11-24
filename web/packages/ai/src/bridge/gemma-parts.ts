// What the Gemma bridge needs from outside the package: the stored model, the LiteRT-LM runtime and their verified
// downloads. A build that can't carry them (a Chrome extension may not load a remote runtime) resolves `#gemma-parts`
// to `gemma-parts-absent.ts` instead, so neither this code nor its download addresses are bundled.

import type { GemmaParts } from "./gemma-bridge.ts";
import { createLiteRtRuntime, type GemmaRuntime } from "./gemma-runtime.ts";
import { GemmaStore, type StoreDirectory } from "./gemma-store.ts";
import { CachedRuntimeFiles, type RuntimeCacheStorage, type RuntimeFiles } from "./runtime-files.ts";

export interface GemmaPartsInput {
    readonly scope: {
        readonly navigator: {
            readonly storage?: {
                getDirectory?(): Promise<StoreDirectory>;
                estimate?(): Promise<StorageEstimate>;
                persist?(): Promise<boolean>;
            };
        };
        readonly caches?: RuntimeCacheStorage;
    };
    /** Every download goes through the egress guard. */
    readonly fetch: typeof globalThis.fetch;
    readonly runtime?: GemmaRuntime | undefined;
    readonly runtimeFiles?: RuntimeFiles | undefined;
}

export function gemmaParts(input: GemmaPartsInput): GemmaParts | null {
    const { scope, fetch } = input;
    const store = new GemmaStore({
        root: () => {
            const storage = scope.navigator.storage;
            if (storage?.getDirectory === undefined) throw new DOMException("no origin storage", "NotFoundError");
            return storage.getDirectory();
        },
        fetch,
        ...(scope.navigator.storage === undefined ? {} : { storage: scope.navigator.storage }),
    });
    const runtimeFiles = input.runtimeFiles ?? new CachedRuntimeFiles({ caches: scope.caches, fetch });
    const runtime = input.runtime ?? createLiteRtRuntime(() => store.open(), runtimeFiles);
    return { store, runtime, runtimeFiles };
}
