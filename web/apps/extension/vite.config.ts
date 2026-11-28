import { readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { build, defaultClientConditions, defineConfig, loadEnv, type InlineConfig, type Plugin } from "vite";
import { buildManifest, ICON_SIZES } from "./src/manifest.ts";
import { fontLicenses } from "./tools/font-licenses.ts";
import { assertNoRemoteCode, writeIcons, writeZip } from "./tools/package.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const outDir = `${here}dist/unpacked`;
const pkg = JSON.parse(readFileSync(`${here}package.json`, "utf8")) as { version: string };

// `@munin/ai` resolves its Gemma parts to the empty variant, so the runtime and its CDN addresses aren't in the package.
const conditions = ["munin-no-gemma", ...defaultClientConditions];

/** Builds one classic script with nothing left to load: a content script and the worker can't fetch chunks. */
function scriptBuild(entry: string, fileName: string): InlineConfig {
    return {
        configFile: false,
        root: here,
        logLevel: "warn",
        resolve: { conditions },
        build: {
            outDir,
            emptyOutDir: false,
            target: "es2022",
            minify: true,
            lib: { entry: `${here}${entry}`, formats: ["iife"], name: "muninScript", fileName: () => fileName },
        },
    };
}

function hasCloud(env: Readonly<Record<string, string>>): boolean {
    const needed = [
        "VITE_FIREBASE_API_KEY",
        "VITE_FIREBASE_APP_ID",
        "VITE_FIREBASE_PROJECT_ID",
        "VITE_FIREBASE_APPCHECK_DEBUG_TOKEN",
    ];
    return needed.every((key) => (env[key] ?? "").trim() !== "");
}

/** Adds the worker, the capture script, the manifest and icons, checks the result, and zips it. */
function packageExtension(mode: string): Plugin {
    return {
        name: "munin-package-extension",
        apply: "build",
        async closeBundle() {
            await build(scriptBuild("src/background/main.ts", "background.js"));
            await build(scriptBuild("src/capture/content.ts", "capture.js"));
            const env = { ...loadEnv(mode, here, "VITE_"), ...process.env } as Record<string, string>;
            const manifest = buildManifest(pkg.version, hasCloud(env));
            writeFileSync(`${outDir}/manifest.json`, `${JSON.stringify(manifest, null, 2)}\n`);
            const favicon = readFileSync(new URL("../site/public/favicon.svg", import.meta.url), "utf8");
            writeIcons(outDir, favicon, ICON_SIZES);
            assertNoRemoteCode(outDir);
            writeZip(outDir, `${here}dist/munin-extension-${pkg.version}.zip`);
        },
    };
}

export default defineConfig(({ mode }) => ({
    root: here,
    base: "",
    plugins: [fontLicenses(import.meta.url), packageExtension(mode)],
    resolve: { conditions },
    oxc: { jsx: { runtime: "automatic", importSource: "preact" } },
    build: { outDir, emptyOutDir: true, target: "es2022", assetsInlineLimit: 0 },
}));
