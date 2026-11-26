import "@munin/ui/theme.css";
import "./panel.css";

import { MuninAi, type BudgetStore } from "@munin/ai";
import { MemoryStore, type SampleFile } from "@munin/memory";
import { App, AppModel, Opening, StorageBlocked } from "@munin/ui";
import { render } from "preact";
import { CaptureCard } from "./capture-card.tsx";
import { CaptureClient } from "./capture-client.ts";

// Read one by one, so the build carries only these values. App Check runs on a debug token here: the reCAPTCHA provider
// needs a remote script, which an MV3 extension can't load.
const firebaseEnv = {
    VITE_FIREBASE_API_KEY: import.meta.env.VITE_FIREBASE_API_KEY,
    VITE_FIREBASE_APP_ID: import.meta.env.VITE_FIREBASE_APP_ID,
    VITE_FIREBASE_PROJECT_ID: import.meta.env.VITE_FIREBASE_PROJECT_ID,
    VITE_FIREBASE_APPCHECK_DEBUG_TOKEN: import.meta.env.VITE_FIREBASE_APPCHECK_DEBUG_TOKEN,
};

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
    const sample = await import("../../../../../shared/sample-memory.json");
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
    const capture = new CaptureClient();
    await capture.start();
    // The AI layer starts first and reports through the model once it exists.
    let app: AppModel | null = null;
    const ai = new MuninAi({
        env: firebaseEnv,
        scope: window,
        mode: AppModel.savedMode(store),
        budgetStore: budgetStore(),
        onEvent: (event) => {
            if (app === null) throw new Error("the ledger isn't open yet");
            return app.record(event);
        },
        onService: (request) => void app?.recordService(request),
    });
    app = new AppModel({
        ai,
        store,
        loadSample,
        channel: new BroadcastChannel("munin-app"),
        beforeErase: () => capture.resetForErase(),
    });
    render(<App model={app} banner={<CaptureCard client={capture} />} startsEmpty />, root);
    await ai.start();
}

const root = document.getElementById("app");
if (root !== null) void boot(root);
