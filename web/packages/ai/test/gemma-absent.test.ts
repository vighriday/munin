import { describe, expect, test, vi } from "vitest";
import { GemmaBridge, GemmaStoreError } from "../src/index.ts";
import { gemmaParts } from "../src/bridge/gemma-parts-absent.ts";
import type { LanguageModelProvider, LanguageModelScope } from "../src/bridge/language-model.ts";

function chromeModel(status: "available" | "unavailable"): LanguageModelProvider {
    return { availability: () => Promise.resolve(status) } as unknown as LanguageModelProvider;
}

function absentBridge(scope: LanguageModelScope, hasWebGpu = vi.fn(() => Promise.resolve(true))) {
    return { bridge: new GemmaBridge({ scope, store: null, runtime: null, runtimeFiles: null, hasWebGpu }), hasWebGpu };
}

describe("a build without Gemma", () => {
    test("resolves to no parts", () => {
        expect(gemmaParts()).toBeNull();
    });

    test("says it isn't packaged, and never wakes the GPU to ask", async () => {
        const { bridge, hasWebGpu } = absentBridge({});
        const snapshot = await bridge.refresh();
        expect(snapshot.gemma).toBe("not-packaged");
        expect(snapshot.active).toBeNull();
        expect(hasWebGpu).not.toHaveBeenCalled();
    });

    test("uses Chrome's built-in model as its on-device engine", async () => {
        const provider = chromeModel("available");
        const scope: LanguageModelScope = { LanguageModel: provider };
        const { bridge } = absentBridge(scope);
        const snapshot = await bridge.refresh();
        expect(snapshot.builtIn).toBe("available");
        expect(snapshot.active).toBe("NANO");
        expect(scope.LanguageModel).toBe(provider);
    });

    test("hides the built-in model when Remote Config has switched it off", async () => {
        const scope: LanguageModelScope = { LanguageModel: chromeModel("available") };
        const { bridge } = absentBridge(scope);
        const snapshot = await bridge.refresh(false);
        expect(snapshot.active).toBeNull();
        expect(scope.LanguageModel).toBeUndefined();
    });

    test("has nothing to download or install", async () => {
        const { bridge } = absentBridge({});
        expect(bridge.downloadBytes).toBe(0);
        await expect(bridge.installWithConsent({ acceptedDownloadBytes: 0 })).rejects.toBeInstanceOf(GemmaStoreError);
    });

    test("removing it, as an erase does, is harmless", async () => {
        const { bridge } = absentBridge({});
        await bridge.refresh();
        await expect(bridge.remove()).resolves.toBeUndefined();
        expect(bridge.snapshot.gemma).toBe("not-packaged");
    });
});
