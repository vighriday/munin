// The AI layer as the app sees it: one object that holds the privacy mode, the engines, the cloud's state and the
// inference service, wired together so that nothing reaches the network except through the router.

import {
    EngineAvailability,
    PrivacyMode,
    type CloudState,
    type DeviceState,
    type EngineAvailability as EngineState,
} from "@munin/router";
import { GemmaBridge, probeWebGpu, type EngineSnapshot } from "./bridge/gemma-bridge.ts";
import { createLiteRtRuntime, type GemmaRuntime } from "./bridge/gemma-runtime.ts";
import { GemmaStore, type StoreDirectory } from "./bridge/gemma-store.ts";
import { CachedRuntimeFiles, type RuntimeCacheStorage, type RuntimeFiles } from "./bridge/runtime-files.ts";
import type { LanguageModelScope } from "./bridge/language-model.ts";
import { EgressBlockedError, EgressGuard, type FetchScope, type ServiceRequest } from "./egress.ts";
import { FirebaseBootstrap, type CloudStartup } from "./firebase-bootstrap.ts";
import { readCloudConfig, type CloudConfig } from "./firebase-config.ts";
import { ModelHandles } from "./handles.ts";
import { HybridInference, type AiEvent } from "./inference.ts";
import { DEFAULT_REMOTE_VALUES, type AiRemoteValues } from "./remote-values.ts";

/** Whether cloud AI can run right now and, if not, why. */
export type CloudStatus =
    | { readonly kind: "ready"; readonly model: string }
    | { readonly kind: "not-configured" }
    | { readonly kind: "no-app-check" }
    | { readonly kind: "sealed" }
    | { readonly kind: "switched-off" }
    | { readonly kind: "offline" }
    | { readonly kind: "over-budget"; readonly limit: number };

export interface AiStatus {
    readonly mode: PrivacyMode;
    readonly cloud: CloudStatus;
    readonly engines: EngineSnapshot;
    /** How far Chrome's own model download has got, from 0 to 1, while Munin is waiting on one. */
    readonly builtInProgress: number | null;
    readonly remote: AiRemoteValues;
    readonly budgetLeft: number;
    readonly online: boolean;
    /** How this build proves itself to App Check, if it has a cloud at all. */
    readonly appCheck: "recaptcha" | "debug" | null;
}

/** A small key-value store for the daily budget. */
export interface BudgetStore {
    getItem(key: string): string | null;
    setItem(key: string, value: string): void;
}

const BUDGET_KEY = "munin.cloud-budget";

// A browser that takes longer than this to report its engines is treated as having none for this request.
const ENGINE_DETECTION_LIMIT_MS = 5000;

/** Today's cloud requests, counted per local day. */
export class DailyBudget {
    private readonly store: BudgetStore;
    private readonly today: () => string;

    constructor(store: BudgetStore, today: () => string = localDay) {
        this.store = store;
        this.today = today;
    }

    used(): number {
        try {
            const saved = JSON.parse(this.store.getItem(BUDGET_KEY) ?? "null") as {
                day?: unknown;
                used?: unknown;
            } | null;
            return saved?.day === this.today() && typeof saved.used === "number" ? saved.used : 0;
        } catch {
            return 0;
        }
    }

    spend(): void {
        this.store.setItem(BUDGET_KEY, JSON.stringify({ day: this.today(), used: this.used() + 1 }));
    }
}

function localDay(): string {
    const now = new Date();
    return `${String(now.getFullYear())}-${String(now.getMonth() + 1)}-${String(now.getDate())}`;
}

/** The browser surface the AI layer runs against: `window`, or a stand-in in tests. */
export interface MuninScope extends FetchScope, LanguageModelScope {
    readonly navigator: {
        readonly onLine: boolean;
        readonly gpu?: { requestAdapter(): Promise<unknown> };
        readonly storage?: {
            getDirectory?(): Promise<StoreDirectory>;
            estimate?(): Promise<StorageEstimate>;
            persist?(): Promise<boolean>;
        };
        readonly connection?: { readonly saveData?: boolean; readonly type?: string };
    };
    readonly document?: { readonly visibilityState: string };
    readonly caches?: RuntimeCacheStorage;
    addEventListener?(type: string, listener: () => void): void;
}

export interface MuninAiOptions {
    readonly env: Readonly<Record<string, unknown>>;
    readonly scope: MuninScope;
    readonly mode: PrivacyMode;
    readonly budgetStore: BudgetStore;
    /** Stores a ledger row. A later call with the same id replaces it. If it rejects, the request isn't sent. */
    readonly onEvent: (event: AiEvent) => void | Promise<void>;
    /** Told about each request to a service other than the AI endpoint. */
    readonly onService?: (request: ServiceRequest) => void;
    /** Replaces the LiteRT-LM runtime; tests never load a real model. */
    readonly gemmaRuntime?: GemmaRuntime;
    /** Replaces the stored LiteRT-LM runtime files in tests. */
    readonly runtimeFiles?: RuntimeFiles;
    /** Replaces App Check and Remote Config start-up in tests. */
    readonly cloudStartup?: CloudStartup;
}

export class MuninAi {
    readonly inference: HybridInference;
    readonly bridge: GemmaBridge;
    private readonly scope: MuninScope;
    private readonly cloudConfig: CloudConfig;
    private readonly bootstrap: FirebaseBootstrap;
    private readonly guard: EgressGuard;
    private readonly budget: DailyBudget;
    private readonly listeners = new Set<() => void>();
    private privacyMode: PrivacyMode;
    private remoteValues: AiRemoteValues = DEFAULT_REMOTE_VALUES;
    private readonly handles: ModelHandles;
    private builtInProgress: number | null = null;
    private detection: Promise<void> | null = null;
    private builtInDownload: AbortController | null = null;
    private readonly onService: ((request: ServiceRequest) => void) | undefined;

    constructor(options: MuninAiOptions) {
        const { scope } = options;
        this.scope = scope;
        this.privacyMode = options.mode;
        this.onService = options.onService;
        this.cloudConfig = readCloudConfig(options.env);
        this.budget = new DailyBudget(options.budgetStore);
        this.bootstrap = new FirebaseBootstrap(
            this.cloudConfig.status === "configured" ? this.cloudConfig.config : null,
            options.cloudStartup,
            options.onService,
        );

        this.guard = new EgressGuard(scope);
        this.guard.sealed = options.mode === PrivacyMode.SEALED;
        this.guard.install();
        this.guard.onActivity(() => {
            this.notify();
        });
        if (options.onService !== undefined) this.guard.onService(options.onService);

        const fetchThroughGuard: typeof globalThis.fetch = (input, init) => scope.fetch(input, init);
        const store = new GemmaStore({
            root: () => {
                const storage = scope.navigator.storage;
                if (storage?.getDirectory === undefined) throw new DOMException("no origin storage", "NotFoundError");
                return storage.getDirectory();
            },
            fetch: fetchThroughGuard,
            ...(scope.navigator.storage === undefined ? {} : { storage: scope.navigator.storage }),
        });
        const runtimeFiles =
            options.runtimeFiles ?? new CachedRuntimeFiles({ caches: scope.caches, fetch: fetchThroughGuard });
        this.bridge = new GemmaBridge({
            scope,
            store,
            runtime: options.gemmaRuntime ?? createLiteRtRuntime(() => store.open(), runtimeFiles),
            runtimeFiles,
            hasWebGpu: () => probeWebGpu(scope.navigator),
        });
        this.bridge.subscribe(() => {
            this.notify();
        });

        this.handles = new ModelHandles({ bootstrap: this.bootstrap, remote: () => this.remoteValues, scope });
        this.inference = new HybridInference({
            handles: this.handles,
            guard: this.guard,
            enginesKnown: () => this.enginesKnown(),
            device: () => this.deviceState(),
            cloud: () => this.cloudState(),
            mode: () => this.privacyMode,
            remote: () => this.remoteValues,
            onDeviceEngine: () => this.bridge.snapshot.active,
            spendBudget: () => {
                this.budget.spend();
                this.notify();
            },
            onEvent: options.onEvent,
            now: Date.now,
            newId: () => crypto.randomUUID(),
        });

        scope.addEventListener?.("online", () => {
            this.notify();
        });
        scope.addEventListener?.("offline", () => {
            this.notify();
        });
    }

    /** Reads the engines' state and, outside Sealed mode, the latest Remote Config values. */
    async start(): Promise<void> {
        await this.detectEngines();
        await this.refreshRemoteConfig();
    }

    /** Finds out which on-device engines this browser has. It touches no network. */
    detectEngines(): Promise<void> {
        this.detection = this.bridge.refresh(this.remoteValues.nanoEnabled).then(
            () => undefined,
            () => undefined,
        );
        return this.detection;
    }

    private async enginesKnown(): Promise<void> {
        const detection = this.detection ?? this.detectEngines();
        let timer: ReturnType<typeof setTimeout> | undefined;
        const limit = new Promise<void>((resolve) => {
            timer = setTimeout(resolve, ENGINE_DETECTION_LIMIT_MS);
        });
        await Promise.race([detection, limit]);
        clearTimeout(timer);
    }

    /**
     * Asks Chrome to fetch its built-in model. Chrome makes that download itself, so Sealed mode refuses it. Call this
     * from a click: Chrome requires a user gesture.
     */
    async downloadBuiltInModel(): Promise<void> {
        if (this.privacyMode === PrivacyMode.SEALED) throw new EgressBlockedError("Sealed mode: nothing downloads");
        const abort = new AbortController();
        this.builtInDownload = abort;
        this.builtInProgress = 0;
        // Chrome fetches this itself, out of sight of the fetch guard, so it's recorded here.
        this.onService?.({ at: Date.now(), host: "Chrome's model service", purpose: "chrome-model" });
        this.notify();
        try {
            await this.handles.downloadBuiltInModel((fraction) => {
                this.builtInProgress = fraction;
                this.notify();
            }, abort.signal);
        } finally {
            this.builtInDownload = null;
            this.builtInProgress = null;
            await this.detectEngines();
            this.notify();
        }
    }

    /** Fetches Remote Config when the mode, the build and the network allow it. A failure keeps the current values. */
    async refreshRemoteConfig(): Promise<void> {
        if (this.privacyMode === PrivacyMode.SEALED) return;
        if (this.cloudConfig.status !== "configured" || !this.scope.navigator.onLine) return;
        try {
            this.remoteValues = await this.bootstrap.fetchRemoteValues();
            await this.bridge.refresh(this.remoteValues.nanoEnabled);
            this.notify();
        } catch {
            // The bundled defaults or the last good values stay in force.
        }
    }

    get mode(): PrivacyMode {
        return this.privacyMode;
    }

    /** Changes the privacy mode. Entering Sealed mode shuts the real Firebase app down at once. */
    async setMode(mode: PrivacyMode): Promise<void> {
        this.privacyMode = mode;
        this.guard.sealed = mode === PrivacyMode.SEALED;
        if (mode === PrivacyMode.SEALED) {
            this.bridge.cancelDownload();
            this.builtInDownload?.abort();
            await this.bootstrap.sealCloud();
        }
        this.notify();
        if (mode !== PrivacyMode.SEALED) await this.refreshRemoteConfig();
    }

    /** How many requests are on their way to the cloud right now. */
    get inFlight(): number {
        return this.guard.inFlight;
    }

    get status(): AiStatus {
        return {
            mode: this.privacyMode,
            cloud: this.cloudStatus(),
            engines: this.bridge.snapshot,
            builtInProgress: this.builtInProgress,
            remote: this.remoteValues,
            budgetLeft: this.budgetLeft(),
            online: this.scope.navigator.onLine,
            appCheck: this.cloudConfig.status === "configured" ? this.cloudConfig.config.appCheck.kind : null,
        };
    }

    subscribe(listener: () => void): () => void {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    }

    private notify(): void {
        for (const listener of this.listeners) listener();
    }

    private budgetLeft(): number {
        return Math.max(0, this.remoteValues.dailyBudget - this.budget.used());
    }

    private cloudStatus(): CloudStatus {
        if (this.cloudConfig.status === "missing") return { kind: "not-configured" };
        if (this.cloudConfig.status === "no-app-check") return { kind: "no-app-check" };
        if (this.privacyMode === PrivacyMode.SEALED) return { kind: "sealed" };
        if (!this.remoteValues.cloudEnabled) return { kind: "switched-off" };
        if (!this.scope.navigator.onLine) return { kind: "offline" };
        if (this.budgetLeft() === 0) return { kind: "over-budget", limit: this.remoteValues.dailyBudget };
        return { kind: "ready", model: this.remoteValues.cloudModel };
    }

    private cloudState(): CloudState {
        return {
            configured: this.bootstrap.cloudConfigured,
            enabled: this.remoteValues.cloudEnabled,
            budgetLeft: this.budgetLeft(),
        };
    }

    private deviceState(): DeviceState {
        const { builtIn, gemma } = this.bridge.snapshot;
        const { navigator: nav, document: doc } = this.scope;
        const nano: EngineState = !this.remoteValues.nanoEnabled
            ? EngineAvailability.ABSENT
            : builtIn === "available"
              ? EngineAvailability.READY
              : builtIn === "downloading"
                ? EngineAvailability.DOWNLOADING
                : EngineAvailability.ABSENT;
        const gemmaState: EngineState =
            gemma === "ready"
                ? EngineAvailability.READY
                : gemma === "downloading" || gemma === "preparing"
                  ? EngineAvailability.DOWNLOADING
                  : EngineAvailability.ABSENT;
        return {
            nano,
            gemma: gemmaState,
            foreground: doc === undefined || doc.visibilityState === "visible",
            online: nav.onLine,
            metered: nav.connection?.saveData === true || nav.connection?.type === "cellular",
        };
    }
}
