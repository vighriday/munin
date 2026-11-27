// Firebase start-up, on the same plan as Android: two apps, and nothing initialized until something needs it.
//
// - "munin-sealed" holds placeholder options and never makes a network call. It serves every on-device-only model, so
//   even Sealed mode calls Firebase AI Logic.
// - The default app is the real project. It starts only when a cloud request is about to run, and is deleted when the
//   user chooses Sealed mode.

import { getAI, GoogleAIBackend, type AI } from "firebase/ai";
import { deleteApp, initializeApp, type FirebaseApp } from "firebase/app";
import type { ServiceRequest } from "./egress.ts";
import type { AppCheckConfig, FirebaseWebConfig } from "./firebase-config.ts";
import {
    DEFAULT_REMOTE_VALUES,
    REMOTE_KEYS,
    sanitizeRemoteValues,
    toConfigDefaults,
    type AiRemoteValues,
} from "./remote-values.ts";

const SEALED_APP_NAME = "munin-sealed";
const SEALED_OPTIONS = Object.freeze({
    apiKey: "munin-sealed-no-network",
    appId: "munin-sealed-no-network",
    projectId: "munin-sealed",
});

const REMOTE_FETCH_INTERVAL_MS = 12 * 60 * 60 * 1000;
const REMOTE_FETCH_TIMEOUT_MS = 10_000;

/** The parts of start-up that reach the network, replaceable in tests. */
export interface CloudStartup {
    activateAppCheck(app: FirebaseApp, config: AppCheckConfig): Promise<void>;
    fetchRemoteValues(app: FirebaseApp): Promise<AiRemoteValues>;
}

/** Raised when a cloud handle is asked for in a build with no Firebase project. */
export class CloudNotConfiguredError extends Error {
    override readonly name = "CloudNotConfiguredError";
}

export class FirebaseBootstrap {
    private readonly config: FirebaseWebConfig | null;
    private readonly startup: CloudStartup;
    private readonly onService: ((request: ServiceRequest) => void) | undefined;
    private sealedApp: FirebaseApp | null = null;
    private cloudApp: FirebaseApp | null = null;
    private appCheck: Promise<void> | null = null;

    constructor(
        config: FirebaseWebConfig | null,
        startup: CloudStartup = sdkCloudStartup,
        onService?: (request: ServiceRequest) => void,
    ) {
        this.config = config;
        this.startup = startup;
        this.onService = onService;
    }

    get cloudConfigured(): boolean {
        return this.config !== null;
    }

    /** The AI instance for on-device-only models. Creating it makes no network call. */
    deviceAi(): AI {
        this.sealedApp ??= initializeApp(SEALED_OPTIONS, {
            name: SEALED_APP_NAME,
            automaticDataCollectionEnabled: false,
        });
        return getAI(this.sealedApp, { backend: new GoogleAIBackend() });
    }

    /** The AI instance for cloud-capable models, with App Check active. */
    async cloudAi(): Promise<AI> {
        const app = this.realApp();
        const appCheckConfig = this.config?.appCheck;
        if (appCheckConfig === undefined) throw new CloudNotConfiguredError("this build has no Firebase project");
        // reCAPTCHA arrives as a script tag, which the fetch guard can't see, so it's recorded here.
        if (this.appCheck === null && appCheckConfig.kind === "recaptcha") {
            this.onService?.({ at: Date.now(), host: "www.google.com", purpose: "app-check" });
        }
        this.appCheck ??= this.startup.activateAppCheck(app, appCheckConfig).catch((error: unknown) => {
            this.appCheck = null;
            throw error;
        });
        await this.appCheck;
        return getAI(app, { backend: new GoogleAIBackend() });
    }

    /** Fetches the Remote Config values. Call only outside Sealed mode. */
    async fetchRemoteValues(): Promise<AiRemoteValues> {
        return sanitizeRemoteValues(await this.startup.fetchRemoteValues(this.realApp()));
    }

    /** Shuts the real app down, for Sealed mode. It starts again on the next cloud request after leaving it. */
    async sealCloud(): Promise<void> {
        const app = this.cloudApp;
        this.cloudApp = null;
        this.appCheck = null;
        if (app !== null) await deleteApp(app);
    }

    private realApp(): FirebaseApp {
        if (this.config === null) throw new CloudNotConfiguredError("this build has no Firebase project");
        const { apiKey, appId, projectId } = this.config;
        this.cloudApp ??= initializeApp({ apiKey, appId, projectId }, { automaticDataCollectionEnabled: false });
        return this.cloudApp;
    }
}

/** The real App Check and Remote Config, loaded only when the cloud is actually about to be used. */
export const sdkCloudStartup: CloudStartup = {
    async activateAppCheck(app, config) {
        const { CustomProvider, initializeAppCheck, ReCaptchaEnterpriseProvider } = await import("firebase/app-check");
        if (config.kind === "debug") {
            (self as unknown as { FIREBASE_APPCHECK_DEBUG_TOKEN?: string }).FIREBASE_APPCHECK_DEBUG_TOKEN =
                config.token;
            // In debug mode the SDK exchanges the token itself, so the provider is never asked and no reCAPTCHA loads.
            const provider = new CustomProvider({
                getToken: () => Promise.reject(new Error("the debug token is exchanged by the SDK")),
            });
            initializeAppCheck(app, { provider, isTokenAutoRefreshEnabled: false });
            return;
        }
        // reCAPTCHA Classic is retired; the hosted site attests with Fraud Defense (reCAPTCHA Enterprise).
        initializeAppCheck(app, {
            provider: new ReCaptchaEnterpriseProvider(config.siteKey),
            isTokenAutoRefreshEnabled: false,
        });
    },

    async fetchRemoteValues(app) {
        const { fetchAndActivate, getBoolean, getNumber, getRemoteConfig, getString } =
            await import("firebase/remote-config");
        const config = getRemoteConfig(app);
        config.defaultConfig = toConfigDefaults(DEFAULT_REMOTE_VALUES);
        config.settings.minimumFetchIntervalMillis = REMOTE_FETCH_INTERVAL_MS;
        config.settings.fetchTimeoutMillis = REMOTE_FETCH_TIMEOUT_MS;
        await fetchAndActivate(config);
        return {
            cloudModel: getString(config, REMOTE_KEYS.cloudModel),
            chatModel: getString(config, REMOTE_KEYS.chatModel),
            cloudEnabled: getBoolean(config, REMOTE_KEYS.cloudEnabled),
            nanoEnabled: getBoolean(config, REMOTE_KEYS.nanoEnabled),
            dailyBudget: getNumber(config, REMOTE_KEYS.dailyBudget),
            nanoInputTokenBudget: getNumber(config, REMOTE_KEYS.nanoInputTokenBudget),
            gemmaInputTokenBudget: getNumber(config, REMOTE_KEYS.gemmaInputTokenBudget),
            promptSet: getNumber(config, REMOTE_KEYS.promptSet),
        };
    },
};
