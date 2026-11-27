import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { defineConfig, type Plugin } from "vite";
import { RUNTIME_CACHE, RUNTIME_PATH } from "../../packages/ai/src/bridge/runtime-files.ts";
import { fontLicenses } from "../extension/tools/font-licenses.ts";

function serviceWorkerSource(shell: string, precache: readonly string[]): string {
    return `// Generated at build time. Keeps the app and the Gemma runtime available offline.
const SHELL = ${JSON.stringify(shell)};
const RUNTIME = ${JSON.stringify(RUNTIME_CACHE)};
const RUNTIME_PATH = ${JSON.stringify(RUNTIME_PATH)};
const PRECACHE = ${JSON.stringify(precache)};

self.addEventListener("install", (event) => {
    event.waitUntil(
        caches
            .open(SHELL)
            .then((cache) => cache.addAll(PRECACHE))
            .then(() => self.skipWaiting()),
    );
});

self.addEventListener("activate", (event) => {
    event.waitUntil(
        caches
            .keys()
            .then((names) =>
                Promise.all(
                    names
                        .filter((name) => name.startsWith("munin-shell-") && name !== SHELL)
                        .map((name) => caches.delete(name)),
                ),
            )
            .then(() => self.clients.claim()),
    );
});

async function cacheFirst(cacheName, request) {
    const cache = await caches.open(cacheName);
    // Hosting varies these responses on headers that make no difference to the bytes.
    const hit = await cache.match(request, { ignoreVary: true });
    if (hit) return hit;
    const response = await fetch(request);
    if (response.ok) await cache.put(request, response.clone());
    return response;
}

async function pageFromNetwork(request) {
    const cache = await caches.open(SHELL);
    try {
        const response = await fetch(request);
        if (response.ok) await cache.put("/", response.clone());
        return response;
    } catch (error) {
        const shell = await cache.match("/", { ignoreVary: true });
        if (shell) return shell;
        throw error;
    }
}

self.addEventListener("fetch", (event) => {
    const { request } = event;
    if (request.method !== "GET") return;
    const url = new URL(request.url);
    if (url.origin !== self.location.origin) return;
    if (url.pathname.startsWith(RUNTIME_PATH)) {
        // Only ever from the cache: the Gemma runtime is installed with the model and never fetched from here.
        event.respondWith(
            caches
                .open(RUNTIME)
                .then((cache) => cache.match(url.pathname))
                .then((hit) => hit ?? new Response(null, { status: 404 })),
        );
    } else if (request.mode === "navigate") {
        event.respondWith(pageFromNetwork(request));
    } else if (url.pathname.startsWith("/assets/")) {
        event.respondWith(cacheFirst(SHELL, request));
    }
});
`;
}

/** Emits the service worker, with the app's hashed files as its precache list. */
function serviceWorker(): Plugin {
    return {
        name: "munin-service-worker",
        apply: "build",
        generateBundle(_options, bundle) {
            // The code, plus the fonts for Latin and Devanagari text, so the app reads the same on its first offline
            // visit. The first page load happens before the worker takes over, so it can't cache these on the way past.
            const assets = Object.keys(bundle).filter(
                (file) =>
                    file.startsWith("assets/") &&
                    (/\.(js|css)$/.test(file) ||
                        /(latin|devanagari)-(wght|opsz)-(normal|italic)-[^/]+\.woff2$/.test(file)),
            );
            const version = createHash("sha256").update(assets.sort().join("\n")).digest("hex").slice(0, 12);
            this.emitFile({
                type: "asset",
                fileName: "sw.js",
                source: serviceWorkerSource(`munin-shell-${version}`, ["/", ...assets]),
            });
        },
    };
}

// The production security headers, so a local preview (and the end-to-end tests) runs under the same policy.
interface HostingFile {
    readonly hosting: { readonly headers: readonly { readonly headers: readonly { key: string; value: string }[] }[] };
}
const hosting = JSON.parse(readFileSync(new URL("firebase.json", import.meta.url), "utf8")) as HostingFile;
const securityHeaders = Object.fromEntries(hosting.hosting.headers[0]?.headers.map((h) => [h.key, h.value]) ?? []);

export default defineConfig({
    plugins: [serviceWorker(), fontLicenses(import.meta.url)],
    oxc: { jsx: { runtime: "automatic", importSource: "preact" } },
    build: { target: "es2022", assetsInlineLimit: 0 },
    preview: { headers: securityHeaders },
});
