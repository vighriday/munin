import "@fontsource-variable/eczar/wght.css";
import "@fontsource/mukta/400.css";
import "@fontsource/mukta/500.css";
import "@fontsource/mukta/700.css";
import "@munin/ui/theme.css";

import { MuninAi, type BudgetStore } from "@munin/ai";
import { MemoryStore, type SampleFile } from "@munin/memory";
import { App, AppModel, Opening, StorageBlocked } from "@munin/ui";
import { render } from "preact";

/** localStorage when the browser allows it, and an in-memory stand-in when it doesn't. */
function budgetStore(): BudgetStore {
    const fallback = new Map<string, string>();
    return {
        getItem(key) {
            try {
                return localStorage.getItem(key) ?? fallback.get(key) ?? null;
            } catch {
                return fallback.get(key) ?? null;
            }
        },
        setItem(key, value) {
            fallback.set(key, value);
            try {
                localStorage.setItem(key, value);
            } catch {
                // The in-memory copy still counts for this visit.
            }
        },
    };
}

async function loadSample(): Promise<SampleFile> {
    const sample = await import("../../../../shared/sample-memory.json");
    return sample.default as SampleFile;
}

async function boot(root: HTMLElement): Promise<void> {
    render(<Opening />, root);
    let store: MemoryStore;
    try {
        store = await MemoryStore.open();
    } catch {
        render(<StorageBlocked />, root);
        return;
    }
    // The AI layer starts first and reports through the model once it exists.
    let app: AppModel | null = null;
    const ai = new MuninAi({
        env: import.meta.env,
        scope: window,
        mode: AppModel.savedMode(store),
        budgetStore: budgetStore(),
        onEvent: (event) => {
            if (app === null) throw new Error("the ledger isn't open yet");
            return app.record(event);
        },
        onService: (request) => void app?.recordService(request),
    });
    const channel = "BroadcastChannel" in window ? new BroadcastChannel("munin-app") : undefined;
    app = new AppModel({ ai, store, loadSample, ...(channel === undefined ? {} : { channel }) });
    render(<App model={app} />, root);
    await ai.start();
}

const root = document.getElementById("app");
if (root !== null) void boot(root);

if (import.meta.env.PROD && "serviceWorker" in navigator) {
    window.addEventListener("load", () => {
        void navigator.serviceWorker.register("/sw.js").catch(() => undefined);
    });
}
