# Munin hybrid AI: design

Status: design for review, 2026-11-18. Applies to the Android app and the new web platform.

## 1. Intent

Munin remembers the short videos a person actually watches and turns them into a private, searchable memory. This design makes **Firebase AI Logic hybrid inference** the spine of every AI feature in Munin, on Android and on the web, for the Firebase #BuildHybridAI hackathon.

The idea that carries the design: **an AI request goes where its data is allowed to go.** Hybrid inference usually means "use the phone when it can, else the cloud". Munin decides per request, by whose data the request carries:

- **Your data** (what you search, what you watched, your habits) runs on-device only.
- **A creator's words** (captions and on-screen text, as they were shown to you) may use the cloud, if you allow it and the topic isn't sensitive. The router sends them there deliberately when the cloud does the job better: translation, a language the phone's model can't handle, a transcript too long for it, or a phone without one.
- **Pixels** never leave the device.

Every answer shows where it was computed, and every byte that left the device is listed, with its reason, in a ledger the user can read.

Munin also brings on-device AI to phones Gemini Nano doesn't support. It plugs open **Gemma 4** into Firebase AI Logic's own on-device interface, so the same SDK call runs Gemini Nano where AICore exists and Gemma 4 everywhere else, including the 2020 phone the demo is filmed on.

## 2. Goals, non-goals, anti-goals

### Goals

1. Every generative call in Munin goes through Firebase AI Logic, on Android and on the web. All four inference modes are used, each for a stated reason.
2. On-device AI on every capable device: Gemini Nano through AICore where available; Gemma 4 through the same Firebase AI Logic on-device slot elsewhere, and in background work, where AICore is blocked.
3. A privacy router: a deterministic, unit-tested policy over typed data origins, so that private data cannot reach a cloud-capable model. Every cloud send is logged with its reason.
4. A complete product: every demo blocker found in the audit is fixed, and every placeholder surface is finished.
5. A second platform: a hosted web app and a Chrome extension with the same router, the same prompts, and the same on-device bridge pattern.
6. Truthful documentation, a current hackathon log in `docs/BASELINE.md`, a 3-minute video script and the Devpost write-up.

### Non-goals

- **iOS.** Apple Foundation Models through Firebase AI Logic need macOS and Xcode; this project is built on Windows.
- **Telemetry products** (Analytics, Crashlytics, Performance Monitoring). They would report on the user, which contradicts the product.
- **Server code** (Cloud Functions). Everything runs on the client; the project stays on the free Spark plan.
- **Text-to-speech and image generation.** Neither strengthens the hybrid story.

### Anti-goals (failure even if it "works")

- Private data reaching the cloud through the SDK's silent fallback.
- Any raw pixel or audio upload.
- Presenting cloud output as on-device output, or the reverse.
- Spoofing device identity or modifying AICore to obtain Gemini Nano on an unsupported phone.
- A claim in the app, the docs or the video that the code does not back.

## 3. Constraints

### Hackathon rules (Official Rules read 2026-11-23, FAQ read 2026-11-18)

- Build with Firebase AI Logic; supported products named: App Check, Remote Config, Firestore, Authentication.
- Platforms: Web (Chrome) or Android integrating **Gemini Nano 4**, or iOS with Apple Foundation Models, all through Firebase AI Logic. A multi-platform solution is preferred.
- "All of your app's AI inference should go through Firebase AI Logic."
- Firebase AI Logic requires App Check, which Firebase has enforced in all projects since 2026-11-02; debug tokens are accepted in submissions.
- Stage One is pass or fail on every submission requirement. Stage Two scores technical implementation, design, impact and idea equally, and judging may include automated AI analysis of the repository.
- The repository must show Firebase AI Logic imported and called at runtime, must be public with an open-source license, and must not contain production API keys, live Google Cloud secrets or personal data.
- An existing project must be significantly updated during the period, with pre-existing work disclosed and a summary of what was built; `docs/BASELINE.md` keeps that log.
- The video is at most 3 minutes, public on YouTube, in English, with no third-party logos, trademarks or content.
- Judges' access stays free until judging ends on 2026-12-16.
- Deadline: 2026-11-30, 2:00 PM PT. Commits after the deadline are not evaluated.

### Platform facts (verified against SDK source and published artifacts)

| Fact | Consequence |
| --- | --- |
| `firebase-ai` 18.2.0, `firebase-ai-ondevice` 16.0.0-beta08 (not in the BoM), `firebase-ai-ksp-processor` 17.0.0 | Exact dependency versions. |
| The KSP processor runs on the KSP 2 API (2.3.6+) | Toolchain upgrade: Kotlin 2.3.21, KSP 2.3.14, AGP 8.13.2, Gradle 8.14.7, Hilt 2.58, Room 2.8.5, kotlinx-serialization 1.11.0. Firebase's own sample uses AGP 9 with Hilt 2.59; Munin stays on AGP 8, because Hilt 2.59 and later require AGP 9 and Gradle 9.1. Build-logic plugins never reference KSP classes, since Gradle compiles them with an embedded Kotlin that cannot read KSP 2.3's metadata. |
| On-device structured output requires `@Generable` data classes | All AI outputs are typed data classes; enum properties, nested classes and lists are supported. |
| `PREFER_ON_DEVICE` falls back to the cloud on **any** on-device exception (`FallbackGenerativeModelProvider`) | Only data that is allowed in the cloud may ever be sent to a `PREFER_*` or cloud model. The router enforces it. |
| Gemini Nano 4 is `OnDeviceModelOption.PREVIEW` (`nano-v4-full`, based on Gemma 4 E4B) or `PREVIEW_FAST` (`nano-v4-fast`, based on E2B); `STABLE` is Gemini Nano 3 or 2 | Munin asks for Nano 4 first, reverts to stable Nano where Nano 4 isn't available, then uses Gemma 4. |
| The on-device engine is a Firebase component behind the public interface `FirebaseAIOnDeviceGenerativeModelFactory`, looked up as an optional provider | Munin can register its own engine (section 5.3). |
| AICore: foreground only, about 4,000 tokens per request, output ideally under 256 tokens, English and Korean validated, per-app quota (`BUSY`, `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`), refuses unlocked bootloaders | The router accounts for each of these. |
| `firebase-ai` merges `INTERNET`, `ACCESS_NETWORK_STATE` and `RECORD_AUDIO` into the manifest | Restore the first two; strip `RECORD_AUDIO`. |
| Gemma 4 E2B and E4B in LiteRT-LM format are Apache-2.0 and ungated on Hugging Face (`litert-community`) | Munin downloads and verifies the model itself. |
| LiteRT-LM Android 0.19.1 supports `ResponseFormat.json(schema)` | Gemma gets constrained JSON decoding on Android. |
| Firebase JS SDK 13.4.0 reads `window.LanguageModel` when a model is created | The web bridge installs a Gemma-backed `LanguageModel` where Chrome's built-in model is missing (section 5.10). |
| Free cloud models (no billing): `gemini-3.5-flash-lite`, `gemini-3.8-flash`, `gemini-4-hydrogen` | Spark plan is enough. |
| App Check debug 20.1.0 reads a fixed token from the string resource `firebase_app_check_debug_token` | The judge build carries a registered token injected at build time. |

### Device and environment

- The demo phone is a OnePlus Nord (Snapdragon 765G, Android 12). It has no AICore, so its on-device engine is Gemma 4 E2B.
- Phones on the ML Kit Gemini Nano list (Pixel 10/11, Galaxy S25/S26, OnePlus 13/15 and others) use Gemini Nano in the foreground.
- The development PC has 16 GB RAM and an RTX 3050 with 4 GB VRAM; builds run Gradle from `E:`.
- No device testing until the build is complete; verification before that is JVM tests, screenshot tests, CI, and the web app in a browser.

## 4. Approaches considered

### 4.1 On-device AI on phones without Gemini Nano

| Approach | Verdict |
| --- | --- |
| Spoof the device or modify AICore to get Gemini Nano | Rejected. Breaks the ML Kit terms; AICore refuses unlocked bootloaders and its allowlist is server-side. The rules require authorized use of third-party tools. |
| Call Gemma directly, beside Firebase AI Logic | Rejected. Those calls bypass Firebase AI Logic, against the FAQ. |
| **Register Munin's engine in Firebase AI Logic's on-device slot** | **Chosen.** One API for every engine. `inferenceSource`, all inference modes and structured output keep working; Gemini Nano is used through Google's own implementation where available. |

### 4.2 Choosing on-device or cloud

| Approach | Verdict |
| --- | --- |
| Let `PREFER_ON_DEVICE` decide every request | Rejected. It sends any request to the cloud on any on-device error. |
| **A privacy router picks the inference mode per request** | **Chosen.** Decides from data origin, sensitivity, language, length, foreground state, quota, network and the user's mode. |

### 4.3 Web scope

| Approach | Verdict |
| --- | --- |
| A hosted demo only | Rejected. A demo is not a product, and the extension is what makes the second platform real. |
| **Hosted app, Chrome extension, import from phone, shared cards, and the Gemma bridge on WebGPU** | **Chosen.** One codebase; the extension captures YouTube Shorts on desktop. |

## 5. Design

### 5.1 Module map

New Android modules:

| Module | Contents |
| --- | --- |
| `core-routing` (pure Kotlin/JVM) | `PrivacyRouter`, its inputs and decisions, data origins, privacy modes, reason codes, the typed payload wrappers, and the shared routing test vectors. No Android dependency, so the same policy can be checked against the web port. |
| `core-ai` (Android library) | Firebase bootstrap, App Check, Remote Config, model factory, the on-device bridge (component registrar, Gemini Nano adapter, Gemma 4 LiteRT-LM adapter, MediaPipe adapter), routing context, schema registry, AI tasks and prompts, the hybrid inference service, Gemma model download. |

Changed modules: `app` (manifest, startup, onboarding, demo-blocker fixes), `core-model` (provenance details), `core-database` (schema v12), `core-datastore` (privacy mode), `core-ml` (engines moulded into the bridge; existing ladder kept), `extractor` (Tier-2 and cards through the hybrid service), `vault` (ledger, card provenance, backup completeness), every `feature-*` module, `observability` (cloud component), `core-ui` (provenance chip, design tokens).

New top-level folders: `web/` (npm workspaces) and `shared/` (routing vectors, prompts, schemas and the sample memory, read by both platforms).

### 5.2 Firebase bootstrap

- **Manual initialization.** Firebase is initialized in code from `BuildConfig` values read from `local.properties` or environment variables (`munin.firebase.apiKey`, `munin.firebase.appId`, `munin.firebase.projectId`); none is committed. `FirebaseInitProvider` is removed from the merged manifest, so nothing starts on its own.
- **Two Firebase apps.**
  - `munin-sealed`: placeholder options, never makes a network call. Serves every `ONLY_ON_DEVICE` model, so even Sealed mode calls Firebase AI Logic.
  - `[DEFAULT]`: the real project, initialized only when the privacy mode allows the cloud and the build has a configuration. With no configuration, the cloud is reported as "not configured in this build" and the app runs fully on-device.
- **App Check.**
  - Debug builds: debug provider. A fixed token is used when `munin.appcheck.debugToken` is set (written to the `firebase_app_check_debug_token` resource); otherwise one is generated and logged.
  - New `judge` build type (based on `release`): debug provider with the baked token. This APK is published on GitHub Releases for judges.
  - `release`: Play Integrity.
- **Remote Config** (fetched only outside Sealed mode, every 12 hours, defaults bundled):

  | Key | Default |
  |---|---|
  | `ai_cloud_model` | `gemini-3.5-flash-lite` |
  | `ai_chat_model` | `gemini-4-hydrogen` |
  | `ai_cloud_enabled` | `true` (kill switch) |
  | `ai_nano_enabled` | `true` (turns the Gemini Nano engine off, leaving Gemma and the cloud) |
  | `ai_cloud_daily_budget` | `300` requests |
  | `ai_nano_input_token_budget` | `3000` |
  | `ai_gemma_input_token_budget` | `3500` |
  | `ai_prompt_set` | `1` |

- **Manifest.** Restore `INTERNET` and `ACCESS_NETWORK_STATE`; strip `RECORD_AUDIO`; keep every telemetry component stripped; keep cleartext traffic disabled; add `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` for the model download; declare `uses-native-library libOpenCL.so` (not required) for the GPU backend.

### 5.3 The on-device bridge

**Registration.** `core-ai` ships a `ComponentRegistrar` that provides `FirebaseAIOnDeviceGenerativeModelFactory`. The registrar from `firebase-ai-ondevice` is removed from the merged manifest (`tools:node="remove"` on its `ComponentDiscoveryService` meta-data), so Munin's is the only provider. Google's `FirebaseAIOnDeviceComponent` is instantiated reflectively (public constructor in bytecode; R8 keep rule) and used as the Gemini Nano engine.

**Composite engine.** The factory returns `MuninOnDeviceModel`, which implements the interop `GenerativeModel` and delegates each request to one engine:

| Engine | Used when | Runtime |
| --- | --- | --- |
| Gemini Nano | App in foreground, AICore model `AVAILABLE`, quota not exhausted, language English or Korean (or no Gemma installed), at most one image | ML Kit Prompt API through Google's own component: Gemini Nano 4 Full (`PREVIEW`), then Nano 4 Fast (`PREVIEW_FAST`), then the stable model (`STABLE`) |
| Gemma 4 | Nano not usable for this request, Gemma installed | LiteRT-LM 0.19.1: GPU backend first, CPU fallback; constrained JSON through `ResponseFormat.json(schema)`; images through the vision backend |
| Gemma (MediaPipe) | A `.task` model the user already installed through the existing flow, and no LiteRT-LM model | Existing `GemmaLlmService` (MediaPipe LLM Inference) |

If no engine can serve the request, the bridge throws `FirebaseAIOnDeviceNotAvailableException` with a reason. `BUSY` is retried with backoff (200 ms, 800 ms, 2 s) before moving to Gemma. A daily-quota error marks Nano exhausted until local midnight.

**Routing context.** The router places a coroutine context element, `RoutingContext`, around each Firebase AI Logic call. Coroutine context reaches the bridge through the SDK's suspend chain and through flow collection. It carries the request id, the engine preference and a trace that records every on-device attempt and why it failed. When a `PREFER_ON_DEVICE` call returns `inferenceSource == IN_CLOUD`, the trace provides the exact reason for the ledger.

**Structured output.** `generateObject` reaches the bridge with the target class. A `SchemaRegistry`, filled at startup with every `@Generable` class Munin uses, gives the bridge the KSP-generated `JsonSchema` for that class. Gemma receives it as a JSON schema string for constrained decoding; the result is decoded with kotlinx.serialization and validated, with one repair retry on failure.

**Status and download.** `checkStatus()` reports `AVAILABLE` when either engine is ready. `download()` starts the AICore download where supported and the Gemma download otherwise.

**Model identity.** Each response's `modelVersion` names the engine (`gemini-nano`, `gemma-4-e2b-litertlm`, `gemma-4-e4b-litertlm`, `gemma-mediapipe`), and provenance records it. Munin says Gemini Nano 4 only when that model served the request.

**Gemma model catalog** (pinned revisions; downloads are SHA-256 verified):

| Device tier | File | Size | SHA-256 |
| --- | --- | --- | --- |
| MID | `litert-community/gemma-4-E2B-it-litert-lm@2d74ac41a33d7da82f39f7d5720a04c68514a103/gemma-4-E2B-it.litertlm` | 2,588,147,712 B | `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c` |
| HIGH | `litert-community/gemma-4-E4B-it-litert-lm@f254b5ba6e36f7d89cc7892e268e9877bc20f0a0/gemma-4-E4B-it.litertlm` | 3,659,530,240 B | `0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0` |
| LOW | none (deterministic rules and, where allowed, the cloud) | | |

- The download runs as a WorkManager job in the foreground (data-sync notification) on unmetered networks by default, resumes with HTTP range requests, and verifies the hash before the file is used. The user can allow mobile data.
- In Sealed mode nothing downloads; the existing "hand over a model file" flow still works.
- Each download is a ledger entry (no personal data, destination `huggingface.co`).
- `ModelCatalog` keeps its MID/HIGH/LOW shape; the Gemma entries become the files above, and EmbeddingGemma stays as the semantic index.

### 5.4 The privacy router

**Inputs** (`RouteRequest`):

| Input | Values |
| --- | --- |
| task | an `AiTask` (5.5) |
| origin | most restrictive across the payload: `PIXELS` > `USER_PRIVATE` > `USER_AGGREGATE` > `CREATOR_TEXT` |
| sensitivity | the existing `SensitivityLevel` (`PUBLIC`, `PERSONAL`, `SENSITIVE`, `EXCLUDED`) from the stored memory and the keyword classifier, plus whether it is **known** (below) |
| language | detected from script and a small Hinglish lexicon (deterministic) |
| estimated tokens | characters ÷ 4 for Latin script, ÷ 2.5 for others |
| device | Nano status and quota, Gemma status, foreground, online, metered network |
| mode | `SEALED`, `BALANCED`, `BOOST` |
| cloud | configured, enabled by Remote Config, daily budget left |

**Known sensitivity.** The keyword classifier today matches English phrases only, so a caption in another language comes back `NONE` and would look safe. Two changes close that gap.

- **Wider lexicons.** The classifier gains Hindi (Devanagari), romanized Hindi and Spanish lexicons alongside English. For text in those languages, its result counts as known.
- **On-device screen.** For any other language, a cloud-bound request first runs the on-device task `SENSITIVITY_SCREEN` (5.5), which returns a `SensitivityCategory`. Its result counts as known.
- **Otherwise unknown.** With no on-device engine to run the screen, sensitivity stays unknown, and unknown is never cloud-eligible.

The on-device model therefore decides whether the cloud may see a caption, before it is sent.

**Policy** (first matching rule wins):

1. `EXCLUDED` → refuse; the data is never processed.
2. `PIXELS`, and the `SENSITIVITY_SCREEN` task that protects the cloud → on-device only.
3. `SENSITIVE` or `PERSONAL` → on-device only. This keeps the existing rule in `core-model`: `PERSONAL` is on-device only and `SENSITIVE` is never cloud-eligible. Unknown sensitivity → screened on the device first (`SCREEN_FIRST`) when the request could otherwise use the cloud and an engine can run the screen; otherwise on-device only.
4. `SEALED` → on-device only.
5. `USER_PRIVATE` or `USER_AGGREGATE`:
   - `BALANCED` → on-device only.
   - `BOOST` → on-device first. If no engine can serve the request, send a **minimized** payload to the cloud: aggregates only (numbers and category labels) for `USER_AGGREGATE`, and only the typed query text for `USER_PRIVATE`. Never memory contents.
6. `CREATOR_TEXT` with known `PUBLIC` sensitivity, `BALANCED` or `BOOST`:
   - In the background with no Gemma installed, on a metered network → deferred to the next foreground catch-up, so background work never spends mobile data.
   - Multi-turn chat → `ONLY_IN_CLOUD`.
   - Translation → `PREFER_IN_CLOUD`. The cloud translates best; offline, the SDK falls back to the on-device model, and Gemma 4 handles Hindi on the phone.
   - Language Gemini Nano isn't validated for (anything but English and Korean), and Gemma not installed → `PREFER_IN_CLOUD`, so Nano is never relied on for Hindi; offline, Nano still makes a best effort.
   - No on-device engine can serve it now (no model installed, Gemini Nano out of quota, or Nano in the background with no Gemma) → `ONLY_IN_CLOUD`.
   - Estimated tokens over the on-device budget → `PREFER_IN_CLOUD`.
   - Otherwise → `PREFER_ON_DEVICE`.
7. Cloud unavailable (not configured, disabled, offline or over budget) turns every cloud-capable decision into on-device only.

"On-device only" with no usable engine falls to the deterministic rules (`RULES`), or to `DEFER` for background work that will run better in the foreground.

**Typed payloads.** `PrivateText` and `PublicText` wrap every prompt input. The model handles are typed: `OnDeviceModel` accepts both; `HybridModel` and `CloudModel` accept only `PublicText` and `MinimizedText`. `MinimizedText` can only be produced by the minimizers, which write the ledger entry. The compiler therefore rejects any code path that hands private text to a cloud-capable model.

**Reason codes.** Every decision carries reason codes with user-facing strings (English and Spanish), for example:

- "Your searches and history stay on this phone"
- "Health, money and other sensitive topics never leave this phone"
- "Images never leave this phone"
- "Sealed mode: nothing leaves this phone"
- "Hindi caption: the on-device model isn't validated for Hindi"
- "Too long for the on-device model"
- "This phone has no on-device model"
- "On-device model was busy"
- "Follow-up chat runs in the cloud"
- "Boost: only totals were sent"
- "Basic rules: no AI model available"
- "Will finish when you open Munin"

### 5.5 AI tasks

| Task | Origin | Output (`@Generable`) | Route | Surface |
| --- | --- | --- | --- | --- |
| `CARD_EXTRACT` | creator text | `CardDraft` (kind enum: recipe, workout, product, place, tutorial, opinion, generic; typed lists: ingredients, steps, items, places; confidence) | `PREFER_ON_DEVICE` | Knowledge cards, catch-up |
| `REEL_SUMMARY` | creator text | `ReelSummary` (one to two sentences, topics) | `PREFER_ON_DEVICE`; background via Gemma | Card header, Recall subtitle |
| `TRANSLATE` | creator text | `Translation` (source language, English text, notes) | `PREFER_IN_CLOUD`; offline, the on-device model | "Translated from Hindi" on cards |
| `SENSITIVITY_SCREEN` | creator text, or a question the user typed | `SensitivityVerdict` (category enum, confidence) | on-device only | Runs before any cloud send of text the lexicons don't cover |
| `QUERY_PLAN` | user private | `QueryPlan` (keywords, expansions, creators, topics, kinds, time window enum, language) | on-device only; Boost: query text only | Ask Munin |
| `ANSWER` | user private | streamed text grounded in the top results, citing them | on-device only | Ask Munin answer |
| `QUIZ` | user private | `QuizItem` (question, options, answer index); answer validated against the real fact | on-device only | Recall Challenge |
| `MIRROR_NARRATIVE` | user aggregate | text, three to four sentences | on-device only; Boost: aggregates only | Mirror "This week" |
| `TOPIC_DIGEST` | user private | `TopicDigest` (learned points with source ids) | on-device only | Topic page "What you've learned" |
| `WEEKLY_NARRATIVE` | user aggregate | text | on-device only; Boost: aggregates only | What Changed |
| `CARD_CHAT` | creator text for suggested questions; user private for typed questions | multi-turn text | suggested questions: `ONLY_IN_CLOUD` (`ai_chat_model`); typed questions: rule 5 (on-device; Boost may send the question plus the card's fields) | Card: "Ask about this card" |
| `FRAME_DESCRIBE` | pixels | `FrameNote` (objects, visible text) | on-device only (Nano with one bitmap, or Gemma vision) | Screen tier, when the user enables it |

Every task keeps its deterministic fallback, so no screen is ever empty because a model is missing. Prompts and schemas live in `shared/prompts/` and are used by both platforms.

**Cards from AI.** `CardDraft` maps onto the existing `TypedExtraction` classes (Recipe, Workout, Product, Place, Tutorial, Opinion), so the existing writer and cards stay. Today only the recipe and product rule extractors exist; AI extraction fills every kind.

**Confidence.** A value found verbatim in the evidence scores 0.90, which is in the HIGH band. Any other value that passes grounding scores 0.75. This matters because the rule extractors top out at 0.80, below the 0.85 HIGH band, which is why the quiz pool and card titles are empty today; grounded AI fields fill them.

**Grounding (`CitationVerifier` v2).**

- Tokenizes letters and digits in any script, not only `[a-z0-9]`.
- For summaries, requires every number, capitalized name and quoted string in the output to appear in the evidence, and at least 30% of the output's content words to come from it. This replaces the 60% overlap rule, which rejected most abstractive summaries.
- For translations, checks only that numbers and names are preserved.

**After a Tier-2 upgrade**, the memory is re-embedded and its card and graph entries are refreshed; today neither happens.

**Non-English captions.**
- Extraction always runs on the original words, so values found verbatim keep the HIGH band and stay in the creator's language.
- The card shows the English translation of the caption beside them.
- Translation runs automatically in catch-up for high-attention reels: rewatched, or an attention score of at least 0.7. Every other non-English card has a Translate button.
- This keeps cloud use inside the daily budget.

**Card chat.**
- The card offers suggested questions per kind, for example "Make it vegetarian", "Scale to four servings", "What can replace this ingredient?" or "Is this place open late?". Each is fixed template text plus the card's fields, so it is the creator's words, and it goes to the cloud chat model.
- A question the user types is user-private text:
  - In Balanced it is answered on-device, single-turn, with the card's fields and the earlier turns as context.
  - In Boost it goes on-device first. If no engine can answer, its sensitivity is screened on-device; only a non-sensitive question goes to the cloud, as the question plus the card's fields, with the notice "Your question will be sent to Gemini".
- `CARD_CHAT` is minimizable, so its minimized form is exactly that question plus the card's fields.

### 5.6 Ledger and provenance

- **`ai_event` table** (Room schema v12, SQLCipher): one row per AI call.
  - Columns: time, task, route, engine (`NANO`, `GEMMA`, `CLOUD`, `RULES`), model id, inference mode, reason codes, latency, estimated tokens.
  - Cloud rows also store the exact payload sent, its byte count and SHA-256.
  - Model downloads, Remote Config fetches and shared-card writes are rows too, with no personal payload.
- **Provenance.**
  - `card_field` gains a `runner_tier` and `model_id` column, so a card field's chip is true.
  - `RunnerTier` mapping: `ON_DEVICE_HIGH` (Nano or Gemma), `ON_DEVICE_LOW` (rules), `CLOUD_OPTIN` (cloud).
- **Chips.** A `ProvenanceChip` in `core-ui` on every AI output, for example "Gemini Nano · on this phone", "Gemma 4 · on this phone", "Gemini · cloud · creator's caption" or "Rules". Tapping a chip opens the routing reason.
- **Flights.** The Privacy Center lists every row that left the device. Totals sit at the top: "0 bytes of your history sent", "0 images sent", "N captions sent this week". The list exports as JSON through the existing allowlisted export.
- **God View** gains a cloud component and engine counters, fed by the existing telemetry bus.

### 5.7 Background work and catch-up

- Tier-1 deterministic extraction stays in the background, unchanged.
- **The capture thread never waits on a model.**
  - AI tasks are queued, never run inline on the capture consumer.
  - The realtime embedding call, which can take up to 8 seconds, moves off that consumer to a background scope.
- The Tier-2 worker runs AI tasks through the router.
  - In the background, Nano is blocked, so it uses Gemma, the cloud (allowed public data on unmetered networks) or defers.
  - Constraints are battery-not-low, and charging for Gemma work. The worker no longer requires device idle or an unmetered network for on-device work.
  - The database key requires an unlocked phone, so a worker that starts while the phone is locked returns `retry` without touching the database (section 6, item 1).
- **Catch-up.** When Munin opens, a foreground queue processes deferred items with Gemini Nano or Gemma: saved and rewatched reels first, then by recency. It shows live progress ("Reading 12 new reels on this phone") while cards fill in.

### 5.8 Privacy modes and consent

- Modes, stored in `SettingsDataStore`:

  | Mode | Behavior |
  |---|---|
  | **Sealed** | No network at all. Firebase AI Logic runs on-device only. |
  | **Balanced** (recommended) | The creator's words may use the cloud by the policy above. |
  | **Boost** | Balanced, plus minimized personal requests when the phone has no on-device model. |

- Onboarding gains a step that explains the three modes with Balanced preselected; the user must tap to continue.
- The step and the Privacy Center also state the cloud's terms: cloud requests use the Gemini Developer API's free tier, under whose terms Google may use what is sent to improve its products. The exact wording is checked against the current terms when the copy is written. The mode can be changed any time in the Privacy Center, which also shows engine status (Nano, Gemma and its download) and whether the database key is hardware-backed.
- `FLAG_SECURE` stays on by default. A Security setting, "Allow screenshots and screen recording", turns it off; the demo is recorded with it on.

### 5.9 Shared cards (Firestore and Authentication)

- **Status.** Not in the submitted build; on the roadmap (section 9, delivery status).
- **Sharing.** "Share card" signs in anonymously and writes the card's public fields to Firestore (`shared_cards/{id}`): kind, title, fields, creator handle, source label, language, created and expiry time, owner uid. It never writes watch history, timestamps of viewing or sensitivity data. The share link opens on the hosted web app at `/c/{id}`.
- **Security rules.**
  - Create: the signed-in owner only, validated fields, an expiry within 31 days.
  - Get: anyone with the id.
  - List and update: no one.
  - Delete: the owner only.
- **Expiry.** A TTL policy on `expiresAt` deletes shared cards after 30 days.
- **Gates.** Sealed mode disables sharing, and a sensitive card can't be shared.
- **Ledger.** Each share is a ledger row.

### 5.9a Sample reels on Android

- **Loading.** "Try with sample reels" (the last onboarding step, and Settings) loads `shared/sample-memory.json`, bundled as an asset, into the vault: 43 original, synthetic reels with captions in English, Hindi, Hinglish and Spanish, written for Munin.
- **Marking.** Each is a normal memory whose source app is `SAMPLE` and which carries a "Sample" chip. The router treats them exactly like captured reels, so every AI feature can be tried without capturing anything.
- **Removal.** "Remove sample reels" deletes them, with all their dependents, through the normal delete path.

### 5.10 Web platform

The workspace lives in `web/`; npm workspaces, TypeScript, Vite, Preact.

| Package | Contents |
| --- | --- |
| `@munin/router` | TypeScript port of the privacy router; passes the same `shared/routing-vectors.json` as the Kotlin router |
| `@munin/ai` | Firebase init, App Check (Fraud Defense, formerly reCAPTCHA Enterprise, on the hosted site; debug token in the extension), Remote Config, the four model handles, the `LanguageModel` bridge, prompts and schemas, structured-output parsing with validation |
| `@munin/memory` | IndexedDB store encrypted with a non-extractable WebCrypto AES-GCM key, search, cards, ledger |
| `@munin/ui` | Screens: Home, Ask Munin, Cards, Card, Mirror, Challenge, Privacy (modes, Flights, engines), Import |
| `apps/site` | Firebase Hosting. Loads a sample memory of original, synthetic reels (`shared/sample-memory.json`; English, Hindi, Hinglish and Spanish captions). Imports a phone backup. Renders shared cards at `/c/{id}`. |
| `apps/extension` (own store: the side panel is the whole app for what the extension captures; the hosted site and the extension keep separate stores and separate model caches) | Chrome MV3 extension. A content script on `youtube.com/shorts/*` records the Short you dwell on (title, channel, description, hashtags), fails closed on unknown page structure, and never runs on other pages or in incognito. A side panel hosts the same UI. |

**The web `LanguageModel` bridge.** Before any model is created, the bridge checks Chrome's built-in `LanguageModel`.

- If it reports available, downloading or downloadable, the bridge leaves it in place.
- Otherwise, on a WebGPU-capable machine and with the user's consent to a 2.3 GB download, it installs a `LanguageModel` implementation backed by `@litert-lm/core` 0.19.0 running `gemma-4-E2B-it-gpu.litertlm` (2,340,870,772 B, SHA-256 `d3cfec6ae2e027a994e51366d44dbf522ec7531a4a35fbbfcd3e9cc9b927afc1`). The runtime loads from jsDelivr, the model from Hugging Face, cached in origin storage.
- Firebase AI Logic's on-device path then runs Gemma 4 in the browser. Structured output on this engine uses the schema in the prompt, validated parsing and one repair retry.
- Responses report `ON_DEVICE`; the UI chip names the engine.

**Import from phone.**

- The Android backup (`MUNINBAK`, PBKDF2-HMAC-SHA256 and AES-256-GCM) is decrypted in the browser with the user's passphrase and loaded into the encrypted store.
- No server sees it.
- The Android backup is extended to carry cards, watch history and the graph (backlog item 8), which this flow depends on.

### 5.11 Firebase products

| Product | Use |
| --- | --- |
| AI Logic | Every generative call, all four inference modes, structured output, streaming |
| App Check | Debug provider (debug and judge builds), Play Integrity (release), Fraud Defense, formerly reCAPTCHA Enterprise (hosted web; reCAPTCHA Classic is retired), debug token (extension) |
| Remote Config | Model names, budgets, kill switch, prompt set |
| Firestore | Shared cards only |
| Authentication | Anonymous, only to own shared cards |
| Hosting | Web app and shared-card pages |

Deliberately not used: Analytics, Crashlytics, Performance Monitoring, Cloud Storage and Cloud Functions.

## 6. Product completeness

Fixed as part of this work (found in the 2026-11-18 audit and the existing backlog):

1. **A start while the phone is locked can wipe the vault, then crash.** This is the most serious bug.
   - **The path.** Hilt opens the database while injecting `MuninApplication`. If the key cannot be unwrapped, `KeystorePassphraseProvider` treats any `GeneralSecurityException` as a recoverable failure and resets the vault material (key file, database, Keystore alias). The retry then throws outside any catch.
   - **When it triggers.** A background job that starts the process while the phone is locked (the Tier-2 worker required device idle) can trigger it.
   - **The fix:**
     - While `KeyguardManager.isDeviceLocked`, the provider throws `VaultLockedException` and never resets.
     - Components that need the database get it lazily through a vault gate that opens after unlock. The crash recorder is installed before anything touches the vault.
     - Workers retry while the phone is locked.
     - Vault material is reset only from the key-recovery screen (item 12), on the user's explicit confirmation.
2. `FLAG_SECURE` makes recordings black: the Security toggle in 5.8.
3. Recall Challenge shows the model instruction as the question: the ladder's `isAvailable` reflects the generative rung; the quiz moves to `QUIZ`.
4. The card's "From this reel" link opens the same card: it opens the source memory.
5. Recall results can't be tapped, and the behavioral leg ignores the query: results open their card; the behavioral leg only re-ranks lexical and semantic hits; an empty result shows "No matches"; FTS results gain an `ORDER BY` on rank.
6. Unreachable routes: What Changed, Replay and Entity get entry points (Mirror, Consumed and card entities).
7. Placeholder surfaces:
   - The Topic digest comes from `TOPIC_DIGEST`.
   - The Mirror topics card shows the topics the router-enabled extraction produces.
   - The Entity page shows facts and memories from the graph.
   - The Replay frame placeholder becomes a text card.
8. Home:
   - Recent rows show the app's display name and open their card.
   - The briefing drops the duplicate count.
   - All English literals in Kotlin move to string resources (English and Spanish).
9. Theme: real typography scale, shape and spacing tokens in `core-ui`.
10. Delete and erase also remove the memory's graph nodes and their edges, empty capture sessions, and queued ingestion jobs (a job's `ingestion_job.memory_id` is set when its memory is saved, and delete finds jobs by either the memory or its watch spans).
11. A reel classified as about a minor keeps no watch span.
12. Losing the database key shows a recovery screen instead of a silent reset.
13. `ExtractionWork` constraints follow 5.7.
14. False "other apps can ask Munin" settings text is removed.
15. `t3Guard` also bans `performGlobalAction`.
16. **Backup v2.**
    - Same container: the `MUNINBAK` header with the version byte set to 2, AES-256-GCM, and PBKDF2-HMAC-SHA256 at 210,000 iterations.
    - The body becomes a JSON document holding memories with provenance, cards, field redactions, revisit state, watch spans, capture sessions and the graph.
    - Version 1 backups still restore.
    - Restore re-runs the sensitivity classifier and drops anything `EXCLUDED`.
    - Embeddings are rebuilt after restore by the re-embed job (item 19).
17. The JDK auto-provisioning comment in `settings.gradle.kts` is corrected.
18. The `Munin\x27s` string escape is fixed.
19. **Embeddings.** `GemmaEmbedder` stamps fallback vectors `stub-bow@1` instead of the EmbeddingGemma id. A re-embed job replaces stub vectors once EmbeddingGemma is installed, and after a restore.
20. Debug-only bars on Home stay off in the judge build.
21. **The screen-reading tier works end to end:**
    - The frame pipeline receives its memory-id supplier.
    - OCR uses ML Kit Text Recognition v2 (bundled model, on-device), so on-screen ingredient lists and prices reach card extraction as the creator's words.
    - **Key frames.** One key frame per memory (downscaled to 384 px, JPEG) is kept on the phone through the existing media blob store, AES-GCM encrypted, and deleted with its memory. Pixels never leave the device.
    - **Frame description.** `FRAME_DESCRIBE` runs in the foreground catch-up on that frame (Gemini Nano with one bitmap, or Gemma's vision backend), never during capture.
    - **Replay.** The key frame replaces Replay's frame placeholder and appears on the card.
    - **More like this.** The card's "More like this" queries the vision vectors (image-to-image similarity).
    - **Image model.** The MediaPipe image-embedder model is added to the download catalog: `mobilenet_v3_small.tflite`, from `https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite`, 4,117,670 B, SHA-256 `bbbb4c51a55a53905af1daec995ca1aae355046f8839bb8c9f5ce9271394bc40`, stored as `vision_embedder.tflite`.
22. The audit export's allowlist gains the new keys (route, engine, inference source, reason), so they aren't redacted.

## 7. Truthfulness

Every user-facing claim of "no internet" or "nothing leaves your phone" is rewritten to state the mode-dependent truth. That covers the onboarding, setup, settings, model, home and recorder strings in English and Spanish, the projection notification, the accessibility service description, code comments, `README.md`, `docs/ARCHITECTURE.md`, `docs/PRIVACY.md` and `CONTRIBUTING.md`. Statements that remain true, such as "your history is stored only on this phone", stay.

## 8. Testing and verification

- **Router.**
  - Table tests for every rule.
  - An exhaustive test over all enum combinations asserts the invariants: pixels, sensitive data and Sealed mode never route to the cloud; private data never routes to the cloud in Balanced; every cloud decision has a reason.
  - `shared/routing-vectors.json` is asserted by the Kotlin and TypeScript suites alike.
- **Bridge.**
  - Unit tests with fake engines: selection, `BUSY` backoff, quota, background, schema decoding and repair.
  - A Robolectric test initializes a Firebase app and calls `Firebase.ai(...).generativeModel(ONLY_ON_DEVICE)`. It proves the call reaches Munin's registered engine and that `inferenceSource` is `ON_DEVICE`.
- **Data.** DAO tests for `ai_event`; a migration test from v11 to v12.
- **UI.** Compose tests for every new or changed screen; Roborazzi screenshot tests for the key screens, reviewed as images.
- **Web.** Vitest for the router, bridge, store and parsing. Playwright end-to-end against the built site, with sample memory and a stubbed cloud. A local smoke run against the real Firebase project.
- **CI.**
  - The existing Android gate.
  - A web job: install, lint, typecheck, test, build.
  - A tag-triggered release job that builds the judge APK and the extension zip.
- **Gemini Nano on real hardware.** An instrumented test, `NanoBridgeDeviceTest`, runs on a Firebase Test Lab physical Pixel from the Nano list (free-tier quota). It downloads the Nano model if needed, then asserts that a call through Munin's bridge reports engine `NANO` and `inferenceSource == ON_DEVICE`.
- **Final verification, after everything is built:**
  - An x86_64 emulator run with Gemma 4 E2B and the real cloud path.
  - The web app on the development PC (Chrome's built-in model or the Gemma bridge).
  - Then the OnePlus Nord, and filming.

## 9. Delivery

- **Workflow.** Each PR is a feature branch with a few feature-sized Conventional Commits, merged with a merge commit after CI passes. Each adds its row to the hackathon log in `docs/BASELINE.md`.
- **Capture focus.** Before submission, capture work goes only into mastering Instagram Reels and YouTube Shorts, as defined in [`docs/ROADMAP.md`](../ROADMAP.md). Other platforms stay on the long-term roadmap.
- **Testing.** Device testing comes last, once everything is built.
- **Order** (also the priority order). Web work interleaves with Android work from item 8 on, while Android CI runs:
  1. Design and plan docs.
  2. Toolchain upgrade.
  3. Vault safety: the locked-start fix (section 6, item 1), the key-recovery screen, and complete delete and erase.
  4. `core-routing`, including the multilingual lexicons.
  5. Firebase bootstrap, manifest and privacy mode.
  6. On-device bridge with Gemini Nano.
  7. Gemma 4 engine and model download.
  8. Ledger, provenance and chips.
  9. AI tasks, schemas, grounding v2 and the hybrid inference service.
  10. Cards, summaries, translation, the sensitivity screen and catch-up.
  11. Ask Munin and Recall fixes.
  12. Mirror, quiz, topic digest and What Changed.
      - Memory Graph v2 and repository views: store the music line and visible counts, write every graph relationship the data supports, and add the graph and activity views on Android and the web.
  13. Card chat and shared cards.
  14. The screen-reading tier: OCR, frame description and vision recall.
  15. Privacy Center, onboarding consent, truthful strings and the screen-recording toggle.
  16. Navigation, Home, theme and string-resource polish.
  17. Remaining backlog fixes, backup v2 and the re-embed job.
  18. Screenshot tests.
  19. Web workspace and router port.
  20. Web AI package and Gemma bridge.
  21. Web store, UI and hosted site.
  22. Chrome extension.
  23. Phone import and shared-card pages.
  24. Documentation rewrite.
  25. Judge build and release workflow.
- **Delivery status, as submitted.**
  - **Shipped in full:** items 1–10, 15, 16, 18–22, 24 and 25. The judge build is published by hand as a GitHub Release.
  - **Item 11:** Ask Munin shipped in the web app. On Android, Recall's search and its fixes shipped, and the router, the schemas and Flights already know the answer task, but there is no Ask screen yet.
  - **Item 12:** Mirror, the Recall Challenge, topic digests and What Changed shipped. Memory Graph v2 and the repository views (the music line, visible counts, the graph and activity views) are on the roadmap.
  - **Item 13:** card chat shipped in the web app. On Android the router and Flights already know the task, but there is no chat screen yet. Shared cards are on the roadmap, so the submitted build uses neither Firestore nor Authentication.
  - **Item 14:** the screen-reading tier isn't offered. Capture reads the player's text through the accessibility service only, and the router still keeps every image on the device.
  - **Item 17:** the backlog fixes shipped. Full-graph backups (backup v2) and the re-embed job are on the roadmap.
  - **Item 23:** phone import and shared-card pages are on the roadmap, with shared cards.
- **Schedule.**
  - Build complete by 2026-11-27.
  - Device verification and filming on 2026-11-28.
  - Submission on 2026-11-29; 2026-11-30 is buffer.
  - The video goes to YouTube by 2026-11-28 so processing finishes in time.
- **The user's steps:**
  - Create the Firebase project: Spark plan, Gemini Developer API, App Check, anonymous Auth, Firestore with the TTL policy, Hosting, and a Fraud Defense (reCAPTCHA Enterprise) site key. Done on 2026-11-26 as project `munin-01`, without Firestore and Auth.
  - Shoot the demo clips on a test channel.
  - Run the Nord test.
  - Upload the video.
  - Make the repository public.

## 10. Submission assets

- **Video (3:00):**

  | Time | Beat |
  |---|---|
  | 0:00–0:20 | The problem and who it's for |
  | 0:20–0:50 | Catch-up filling cards, with Gemini Nano 4 on a supported phone and Gemma 4 on the Nord, each named on its chip |
  | 0:50–1:30 | Ask Munin, plus one non-English caption translated in the cloud, shown in English, with its Flights entry |
  | 1:30–2:00 | A health reel that stays on the phone, airplane mode, Sealed mode |
  | 2:00–2:25 | Mirror and the Recall Challenge |
  | 2:25–2:50 | Chrome: the extension capturing Shorts, the hosted app, and a shared card opening from the phone |
  | 2:50–3:00 | Close: "Memory stays home. Only thought flies." |

  As submitted, shared cards didn't ship, so the desktop beat shows the landing page, the hosted app and the extension. Ask Munin is filmed in the web app, where it runs.

  Only the entrant's own test posts appear. The video shows no third-party logos, trademarks, ads or content, and any non-English text carries English subtitles.

- **Devpost write-up:**
  - The problem.
  - How Firebase AI Logic is used, per mode and per task.
  - The bridge.
  - The router and ledger.
  - Platforms.
  - What was built during the period (from `docs/BASELINE.md`).
  - Pre-existing code disclosure.
  - Testing instructions for the judge APK, the hosted site and the extension.

## 11. Left to the builder

- Internal class and file names beyond those named here.
- Exact prompt wording within the stated outputs.
- Visual details within the design tokens.
- Test case selection beyond the invariants listed.
