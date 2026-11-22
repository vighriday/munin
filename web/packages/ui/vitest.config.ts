import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

// The tests run the real Firebase AI SDK. Node would resolve its server build, which has no on-device path, so point
// them at the browser build the site ships.
const browserAi = fileURLToPath(new URL("../../node_modules/@firebase/ai/dist/esm/index.esm.js", import.meta.url));

export default defineConfig({
    resolve: { alias: { "@firebase/ai": browserAi } },
    oxc: { jsx: { runtime: "automatic", importSource: "preact" } },
    test: {
        server: { deps: { inline: [/firebase/] } },
    },
});
