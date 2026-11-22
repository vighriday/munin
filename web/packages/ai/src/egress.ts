// The last gate before the network. The Firebase SDK sends an on-device-only request to the cloud when it finds no
// `LanguageModel`, so policy alone isn't enough: every request to the AI endpoint passes through here, is refused
// unless the router opened a permit for it, and is recorded byte for byte before it leaves.

import { sha256Text } from "./sha256.ts";

/** The Firebase AI Logic endpoint, used whichever Gemini backend is configured. */
export const AI_LOGIC_HOST = "firebasevertexai.googleapis.com";

/** What actually left the device in one request. */
export interface EgressRecord {
    readonly at: number;
    readonly host: string;
    /** The exact request body. */
    readonly payload: string;
    readonly bytes: number;
    readonly sha256: string;
}

/** Why the page talked to a service other than the AI endpoint. None of these requests carries personal data. */
export type ServicePurpose =
    "remote-config" | "app-check" | "installation" | "model-download" | "model-runtime" | "chrome-model" | "other";

/** A request to a service other than the AI endpoint. */
export interface ServiceRequest {
    readonly at: number;
    readonly host: string;
    readonly purpose: ServicePurpose;
}

function purposeOf(hostname: string): ServicePurpose {
    switch (hostname) {
        case "firebaseremoteconfig.googleapis.com":
            return "remote-config";
        case "content-firebaseappcheck.googleapis.com":
            return "app-check";
        case "firebaseinstallations.googleapis.com":
            return "installation";
        case "huggingface.co":
            return "model-download";
        case "cdn.jsdelivr.net":
            return "model-runtime";
        default:
            return "other";
    }
}

/** Thrown in place of a request the guard refused to send. */
export class EgressBlockedError extends Error {
    override readonly name = "EgressBlockedError";
}

type Fetch = typeof globalThis.fetch;

/** A scope whose `fetch` the guard wraps: the window, or a stand-in in tests. */
export interface FetchScope {
    fetch: Fetch;
    readonly location?: { readonly origin: string };
}

export class EgressGuard {
    private readonly scope: FetchScope;
    private readonly now: () => number;
    private original: Fetch | null = null;
    private permit: ((record: EgressRecord) => void | Promise<void>) | null = null;
    private sealedMode = false;
    private sending = 0;
    private activityListener: ((sending: number) => void) | null = null;
    private serviceListener: ((request: ServiceRequest) => void) | null = null;

    constructor(scope: FetchScope, now: () => number = Date.now) {
        this.scope = scope;
        this.now = now;
    }

    /** In Sealed mode no request leaves for another origin at all. */
    set sealed(sealed: boolean) {
        this.sealedMode = sealed;
    }

    get sealed(): boolean {
        return this.sealedMode;
    }

    /** How many requests to the AI endpoint are in the air right now. */
    get inFlight(): number {
        return this.sending;
    }

    /** Tells `listener` whenever {@link inFlight} changes. */
    onActivity(listener: (sending: number) => void): void {
        this.activityListener = listener;
    }

    /** Tells `listener` about each request to another service, so those are on the record as well. */
    onService(listener: (request: ServiceRequest) => void): void {
        this.serviceListener = listener;
    }

    /** Wraps the scope's `fetch`. Safe to call twice. */
    install(): void {
        if (this.original !== null) return;
        const original = this.scope.fetch.bind(this.scope);
        this.original = original;
        this.scope.fetch = (input, init) => this.guarded(original, input, init);
    }

    /** Puts the original `fetch` back. */
    uninstall(): void {
        if (this.original === null) return;
        this.scope.fetch = this.original;
        this.original = null;
    }

    /**
     * Runs `call` with permission to reach the AI endpoint. `onSend` receives each request's record and the request
     * leaves only after it settles; if it rejects, the request is not sent. Only one call runs at a time (the inference
     * queue sees to it), so a permit can't cover someone else's request.
     */
    async withPermit<T>(onSend: (record: EgressRecord) => void | Promise<void>, call: () => Promise<T>): Promise<T> {
        if (this.sealedMode) throw new EgressBlockedError("Sealed mode: nothing may be sent");
        this.permit = onSend;
        try {
            return await call();
        } finally {
            this.permit = null;
        }
    }

    private setSending(sending: number): void {
        this.sending = sending;
        this.activityListener?.(sending);
    }

    private async guarded(original: Fetch, input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
        const url = parseUrl(input, this.scope.location?.origin);
        if (url === null || url.protocol === "data:" || url.protocol === "blob:") return original(input, init);
        if (this.sealedMode && url.origin !== this.scope.location?.origin) {
            throw new EgressBlockedError(`Sealed mode: blocked a request to ${url.host}`);
        }
        // An on-device-only model's cloud address. Reaching this line means the SDK tried to leave the device.
        if (url.hostname.endsWith(".invalid")) {
            throw new EgressBlockedError("an on-device-only model tried to use the cloud");
        }
        if (url.host === AI_LOGIC_HOST) {
            if (this.permit === null) throw new EgressBlockedError("no routing decision allows this request");
            // A body this guard can't read can't be recorded, and an unrecorded request doesn't leave.
            if (typeof init?.body !== "string") {
                throw new EgressBlockedError("an AI request whose body cannot be recorded");
            }
            const payload = init.body;
            await this.permit({
                at: this.now(),
                host: url.host,
                payload,
                bytes: new TextEncoder().encode(payload).length,
                sha256: sha256Text(payload),
            });
            this.setSending(this.sending + 1);
            try {
                return await original(input, init);
            } finally {
                this.setSending(this.sending - 1);
            }
        }
        if (url.origin !== this.scope.location?.origin) {
            this.serviceListener?.({ at: this.now(), host: url.host, purpose: purposeOf(url.hostname) });
        }
        return original(input, init);
    }
}

function parseUrl(input: RequestInfo | URL, base: string | undefined): URL | null {
    const raw = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    try {
        return new URL(raw, base);
    } catch {
        return null;
    }
}
