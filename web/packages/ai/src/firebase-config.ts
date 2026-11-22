// The Firebase project comes only from VITE_FIREBASE_* variables at build time. Nothing is committed, and a build
// without them runs fully on the device and says the cloud is not configured.

/** How this build proves itself to App Check. */
export type AppCheckConfig =
    { readonly kind: "recaptcha"; readonly siteKey: string } | { readonly kind: "debug"; readonly token: string };

export interface FirebaseWebConfig {
    readonly apiKey: string;
    readonly appId: string;
    readonly projectId: string;
    readonly appCheck: AppCheckConfig;
}

/** Why this build has no usable cloud, or the configuration when it has one. */
export type CloudConfig =
    | { readonly status: "configured"; readonly config: FirebaseWebConfig }
    | { readonly status: "missing" }
    | { readonly status: "no-app-check" };

function value(env: Readonly<Record<string, unknown>>, key: string): string | null {
    const raw = env[key];
    return typeof raw === "string" && raw.trim() !== "" ? raw.trim() : null;
}

/**
 * Reads the configuration from a Vite `import.meta.env`. Firebase AI Logic requires App Check, so a project with no
 * reCAPTCHA site key or debug token counts as not usable. A debug token, when set, wins: it exists for local runs.
 */
export function readCloudConfig(env: Readonly<Record<string, unknown>>): CloudConfig {
    const apiKey = value(env, "VITE_FIREBASE_API_KEY");
    const appId = value(env, "VITE_FIREBASE_APP_ID");
    const projectId = value(env, "VITE_FIREBASE_PROJECT_ID");
    if (apiKey === null || appId === null || projectId === null) return { status: "missing" };
    const token = value(env, "VITE_FIREBASE_APPCHECK_DEBUG_TOKEN");
    const siteKey = value(env, "VITE_FIREBASE_RECAPTCHA_SITE_KEY");
    if (token !== null) {
        return { status: "configured", config: { apiKey, appId, projectId, appCheck: { kind: "debug", token } } };
    }
    if (siteKey !== null) {
        return { status: "configured", config: { apiKey, appId, projectId, appCheck: { kind: "recaptcha", siteKey } } };
    }
    return { status: "no-app-check" };
}
