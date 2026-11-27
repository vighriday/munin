# Munin on the web

**Try it:** the web app runs at [munin-01.web.app/app](https://munin-01.web.app/app/), under the landing page at [munin-01.web.app](https://munin-01.web.app), with a sample memory of 43 reels, so every screen works on first load. The Chrome extension is attached to the [latest release](https://github.com/vighriday/munin/releases/latest) as a zip: unzip it, open `chrome://extensions`, turn on Developer mode, choose **Load unpacked** and pick the unzipped folder. The hosted app proves itself to App Check with Fraud Defense. The released extension is built without a Firebase project, so it runs on Chrome's built-in model or the rules; its cloud path is the same code the hosted app runs.

An npm workspace for Munin's web platform. It needs Node 24.15 or later within 24.x, or Node 26 or later, and npm 10 or later. The locked Firebase and DOM test dependencies require these versions.

| Package                             | What it is                                                                                                                                |
| ----------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| [`@munin/router`](packages/router/) | The privacy router, ported from the Android app's `core-routing` module: it decides where each AI request runs, by whose data it carries. |
| [`@munin/ai`](packages/ai/)         | Firebase AI Logic with its four inference modes, the Gemma 4 `LanguageModel` bridge, the shared prompts, and validated structured output. |
| [`@munin/memory`](packages/memory/) | The encrypted IndexedDB store, search, cards, the Mirror, the Recall Challenge and the ledger of everything that left the device.         |
| [`@munin/ui`](packages/ui/)         | The screens: Home, Ask Munin, Cards, Card, Mirror, Challenge and Privacy.                                                                 |
| [`apps/site`](apps/site/)           | The hosted web app (Vite, Preact, Firebase Hosting). It loads the sample memory from `shared/sample-memory.json`.                         |
| [`apps/extension`](apps/extension/) | The Chrome extension (Manifest V3): the same app in a side panel, with its own store, and capture of YouTube Shorts and Instagram Reels.  |

## Commands

Run them from `web/`:

```sh
npm ci                # install the exact versions in package-lock.json
npm run lint          # ESLint, with type-aware rules
npm run typecheck     # TypeScript in strict mode
npm test              # Vitest
npm run format:check  # Prettier; `npm run format` fixes what it reports
npm run build         # build the site into apps/site/dist and the extension into apps/extension/dist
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
| `VITE_FIREBASE_RECAPTCHA_SITE_KEY`   | The Fraud Defense (reCAPTCHA Enterprise) site key registered in App Check    |
| `VITE_FIREBASE_APPCHECK_DEBUG_TOKEN` | Local runs only: a registered debug token. Never set it for a public deploy. |

## The Chrome extension

`npm run build` leaves the unpacked extension in `apps/extension/dist/unpacked` and a zip beside it. To try it, open `chrome://extensions`, turn on Developer mode, choose **Load unpacked** and pick that folder. The toolbar button opens the side panel. It needs Chrome 138 or later.

The zip is reproducible: its entries are sorted, carry one fixed timestamp and aren't compressed, and the icons are drawn from the site's favicon without a compressor, so the same source gives the same bytes.

**What it may do.** It installs with no access to any site. Each site's switch in the panel asks Chrome for that one host and gives the access back when it's turned off. Capture never runs in an incognito window.

**What capture does.** The service worker injects the capture script only on `www.youtube.com/shorts/<id>` and Instagram's full-page `/reels/<id>/` and `/reel/<id>/`, including when the site moves there without loading a page. The script stops the moment the address leaves that list. On each look at the page:

1. **Deny first.** An open dialog, comment list, message UI or text field means nothing is read. These rules look at elements, roles and links, never at words, so they hold in any interface language. The one exception is Instagram's sponsored label, which has no structure of its own: it's matched as a whole element against each language's exact label, outside the caption.
2. **Then allow.** A page counts as a player only when a video fills the window and the reel's own structure surrounds it. If not, nothing is captured, and after a few seconds the panel says the site changed.
3. **Read.** Creator, visible caption or description, hashtags and music. Never comments.
4. **Count.** Watch time runs only while the tab is visible and the video is really moving. The video id is the reel's boundary: replays and later viewings update one memory.
5. **Classify, then store.** The on-device sensitivity classifier runs before anything is written. An excluded result stores nothing, and removes whatever an earlier reading of that reel had stored. Ads are never stored.

**AI.** The panel uses the same `MuninAi`, router and ledger as the site. Manifest V3 forbids remotely hosted code, so the Gemma bridge is left out of this build (`@munin/ai` resolves `#gemma-parts` to an empty variant) and Chrome's built-in model is the on-device engine. The build fails if the package refers to a CDN. Without a Firebase project it runs on the device or with the built-in rules. To connect one, set `VITE_FIREBASE_API_KEY`, `VITE_FIREBASE_APP_ID`, `VITE_FIREBASE_PROJECT_ID` and `VITE_FIREBASE_APPCHECK_DEBUG_TOKEN` when building: the extension can't load reCAPTCHA, so it proves itself to App Check with a debug token, which anyone holding the build can read. Build with one only for a copy you control. The content-security policy lists the Firebase hosts only in a build that has them.
