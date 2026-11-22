// Builds the site with an invented Firebase project, for the end-to-end tests that stub the cloud. The values live here
// rather than in an env file so that nothing that looks like a project configuration is ever committed.

import process from "node:process";
import { fileURLToPath, URL } from "node:url";
import { build } from "vite";

Object.assign(process.env, {
    VITE_FIREBASE_API_KEY: "e2e-stub-not-a-real-key",
    VITE_FIREBASE_APP_ID: "1:000000000000:web:e2e0stub",
    VITE_FIREBASE_PROJECT_ID: "munin-e2e-stub",
    VITE_FIREBASE_APPCHECK_DEBUG_TOKEN: "00000000-0000-4000-8000-000000000000",
});

await build({
    root: fileURLToPath(new URL("..", import.meta.url)),
    logLevel: "warn",
    build: { outDir: "dist-cloud-stub" },
});
