# Munin on the web

An npm workspace for Munin's web platform. It needs Node 22.13 or a later LTS release, and npm 10 or later.

| Package                             | What it is                                                                                                                                |
| ----------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| [`@munin/router`](packages/router/) | The privacy router, ported from the Android app's `core-routing` module: it decides where each AI request runs, by whose data it carries. |
| [`@munin/ai`](packages/ai/)         | Firebase AI Logic with its four inference modes, the Gemma 4 `LanguageModel` bridge, the shared prompts, and validated structured output. |
| [`@munin/memory`](packages/memory/) | The encrypted IndexedDB store, search, cards, the Mirror, the Recall Challenge and the ledger of everything that left the device.         |
| [`@munin/ui`](packages/ui/)         | The screens: Home, Ask Munin, Cards, Card, Mirror, Challenge and Privacy.                                                                 |
| [`apps/site`](apps/site/)           | The hosted web app (Vite, Preact, Firebase Hosting). It loads the sample memory from `shared/sample-memory.json`.                         |

## Commands

Run them from `web/`:

```sh
npm ci                # install the exact versions in package-lock.json
npm run lint          # ESLint, with type-aware rules
npm run typecheck     # TypeScript in strict mode
npm test              # Vitest
npm run format:check  # Prettier; `npm run format` fixes what it reports
npm run build         # build the site into apps/site/dist
npm run test:e2e      # Playwright against the built site, with the cloud stubbed
npm run dev --workspace @munin/site   # the site with hot reload
```

CI runs the same checks on every pull request and every push to `main`. Formatting follows the repository's `.editorconfig`. The end-to-end tests need a Chromium from `npx playwright install chromium`.

To deploy, build with the variables below set, then run `firebase deploy --only hosting` from `apps/site`. Its `firebase.json` holds the security headers, and `vite preview` serves the same ones, so the end-to-end tests run under the production Content-Security-Policy.

## One policy on both platforms

`@munin/router` must make exactly the decisions the Kotlin router makes. Both test suites run every case in [`shared/routing-vectors.json`](../shared/routing-vectors.json), so a change to the policy goes into both routers and that file together, or one of the suites fails.

The port follows Kotlin down to the details that decide edge cases: text is read one UTF-16 code unit at a time, lower-casing ignores the locale, and integer arithmetic wraps at 32 bits, as Kotlin's `Int` does.

## How an AI request runs

Every generative call goes through `HybridInference` in `@munin/ai`:

1. **Route.** `@munin/router` decides from whose data the request carries, its sensitivity and language, the engines on this device, the privacy mode and the state of the cloud.
2. **Run.** The decision picks one of four handles, one per Firebase AI Logic inference mode. Only the on-device handle accepts a prompt that may hold private text; the compiler rejects anything else.
3. **Validate.** A structured reply is checked against its schema from [`shared/prompts/tasks.json`](../shared/prompts/tasks.json), with one repair turn. If no model can answer, the deterministic fallback does.
4. **Record.** A ledger event says what ran, where and why. A cloud request is recorded byte for byte by the egress guard, and the row is stored before the request leaves; if it can't be stored, the request isn't sent. The guard also refuses any request to the AI endpoint that the router did not allow.

The guard is there because of how the SDK behaves: with no `LanguageModel` on the page, a model created with `ONLY_ON_DEVICE` calls the cloud. Munin checks for an engine first, gives on-device models an unroutable cloud address, and blocks the request at `fetch` if anything still tries.

### The Gemma bridge

If Chrome's built-in model is available, downloading or downloadable, Munin leaves it alone. Otherwise, on a machine with WebGPU and only after the user agrees to the download (the 2.3 GB model and its runtime), it fetches Gemma 4 E2B, verifies its SHA-256, and installs a `LanguageModel` backed by LiteRT-LM, so the same Firebase call runs Gemma in the browser. The model comes from Hugging Face and the runtime from jsDelivr, both at pinned versions and checked against pinned hashes. The model is kept in origin-private storage. The runtime is kept in Cache Storage and served from this origin by the service worker, so once installed, Gemma starts with no request to anyone else, including in Sealed mode.

### Connecting a Firebase project

Without a project, everything runs on the device or with the deterministic rules, and the app says the cloud isn't configured. To connect one, set these when building; none of them belongs in the repository:

| Variable                             | Value                                                                        |
| ------------------------------------ | ---------------------------------------------------------------------------- |
| `VITE_FIREBASE_API_KEY`              | The web app's API key                                                        |
| `VITE_FIREBASE_APP_ID`               | The web app's ID                                                             |
| `VITE_FIREBASE_PROJECT_ID`           | The project ID                                                               |
| `VITE_FIREBASE_RECAPTCHA_SITE_KEY`   | The reCAPTCHA v3 site key registered in App Check                            |
| `VITE_FIREBASE_APPCHECK_DEBUG_TOKEN` | Local runs only: a registered debug token. Never set it for a public deploy. |
