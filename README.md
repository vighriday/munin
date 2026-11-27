<p align="center">
  <img src="docs/assets/munin-overview.svg" alt="Munin. Your scroll, remembered. Capture Reels and Shorts, recall the idea, and reflect on your viewing. Private memory on Android." width="100%" />
</p>

# Munin

**Private memory for your scroll.**

[![Android 10+](https://img.shields.io/badge/Android-10%2B-3B5BDB?style=flat-square)](#build-and-try-it)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat-square)](gradle/libs.versions.toml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-748FFC?style=flat-square)](LICENSE)
[![Early preview](https://img.shields.io/badge/Status-early_preview-E9B44C?style=flat-square)](#status)

The recipe you meant to try. The product you forgot to save. The idea you remember seeing, but can't find again.

Munin is an Android app, a web app and a Chrome extension that turn the Instagram Reels and YouTube Shorts you spend time watching into an encrypted, searchable memory. It reads the text the player exposes, notices what held your attention, and keeps the creator, caption and extracted details together so you can revisit them later. Capture and storage stay on your device, with no account and no server of Munin's own.

Every AI feature runs through **Firebase AI Logic hybrid inference**: Gemini Nano 4 on the device where the phone has it, Gemma 4 in the same on-device slot where it doesn't, and Gemini in the cloud only when a privacy router allows it. Your searches and history never leave the device; a creator's public caption may, when that helps and you allow it; and every request that leaves is listed, byte for byte, before it goes.

[Try it](#try-it) · [Hybrid AI](#hybrid-ai-with-firebase-ai-logic) · [How it works](#how-it-works) · [Privacy](#privacy-by-design) · [Build it](#build-and-try-it) · [Status](#status) · [Architecture](docs/ARCHITECTURE.md)

## Try it

| Where | How | What you need |
| --- | --- | --- |
| **On the web** | Open the web app at [munin-01.web.app/app](https://munin-01.web.app/app/). It loads a sample memory of 43 reels into an encrypted store in your browser, so every screen works straight away. The [landing page](https://munin-01.web.app) shows the idea in a minute. | Chrome or another current browser. Chrome's built-in model runs on the device where it is available; elsewhere the app offers to install Gemma 4 or answers with the cloud and the rules. |
| **On Android** | Install the judge APK from the [latest release](https://github.com/vighriday/munin/releases/latest), open it, and choose **Try with sample reels** to try every screen without capturing anything. | Android 10 or newer. The judge build is connected to the Firebase project and attested by App Check. |
| **In Chrome** | Download the extension zip from the same release, unzip it, open `chrome://extensions`, turn on Developer mode and choose **Load unpacked**. | Chrome 138 or newer. |

The sample reels are written for Munin and contain no third-party content. To capture your own, follow [First run](#first-run).

## From watching to remembering

| What you want to do | What Munin provides |
| --- | --- |
| **Remember without saving every reel** | A read-only capture pipeline turns a completed watch span into a memory, using the creator, caption and viewing context. |
| **Find an idea again** | Recall combines full-text search, a vector index, attention signals and related memories through Reciprocal Rank Fusion. |
| **Keep the useful details** | Knowledge cards organize recipe and product fields; creator, topic and entity pages connect related memories. |
| **Understand your viewing** | Mirror describes patterns such as top creators, dwell time, replays and time of day. |
| **Revisit what you learned** | Reflect offers a fact-based quiz, a session replay and a week-over-week comparison. |
| **Know where an answer came from** | Extracted fields carry confidence and provenance so an inference can be distinguished from directly captured evidence. |

**Models are optional.** Capture and extraction work without installing a language model, and every AI feature has a deterministic fallback, so Munin works the same in Sealed mode, offline, or on a phone with no model at all. The default vector fallback matches shared words; meaning-based retrieval requires an installed embedding model.

## Hybrid AI with Firebase AI Logic

Every generative request in Munin, on Android and on the web, goes through one service, `HybridInference`, which calls Firebase AI Logic:

```mermaid
flowchart LR
    task["AI task<br/>summary, card, answer, translation, quiz"] --> router{"Privacy router<br/>whose data? how sensitive?<br/>which mode? which engines?"}
    router -->|"your data, sensitive topics,<br/>images, Sealed mode"| device["ONLY_ON_DEVICE<br/>Gemini Nano 4, or Gemma 4<br/>in the same slot"]
    router -->|"a creator's public words"| hybrid["PREFER_ON_DEVICE<br/>PREFER_IN_CLOUD<br/>ONLY_IN_CLOUD"]
    router -->|"no engine, no cloud"| rules["Deterministic rules"]
    device --> check["Validate<br/>schema + grounding,<br/>one repair turn"]
    hybrid --> ledger["Ledger row written<br/>before the request leaves"] --> check
    check --> chip["Answer with a chip naming<br/>the engine that made it"]
    rules --> chip
```

1. **Route.** The privacy router, the same policy in Kotlin and TypeScript and pinned by [65 shared test cases](shared/routing-vectors.json), picks one of Firebase AI Logic's four inference modes for each request. What you searched, watched or did stays on the device. A creator's caption may go to the cloud in Balanced or Boost mode, when its topic is known to be public: a sensitivity screen runs on the device before any caption in an unchecked language is allowed out. Images never leave.
2. **Run.** Each mode is a separate model handle, and only the on-device handle accepts private text, so the compiler rejects code that would hand your data to a cloud-capable model. On Android, the on-device mode asks for **Gemini Nano 4** (`OnDeviceModelOption.PREVIEW`). On phones without Nano, Munin's registrar puts **Gemma 4** on LiteRT-LM into the same on-device slot, so the same Firebase call still runs on the phone. On the web, Chrome's built-in model is the on-device engine, and Munin can install Gemma 4 behind the same `LanguageModel` interface.
3. **Validate.** Structured answers are checked against their JSON schema, summaries against the creator's own words, and answers against the sources they cite. A bad answer gets one repair turn; a second bad answer falls back to the rules rather than guessing.
4. **Record.** Before anything leaves, the AI ledger stores what will be sent, with its size and SHA-256 digest. If the row can't be written, the request isn't sent. The app's Flights screen lists every request, and each answer carries a chip naming its engine, such as "Gemini Nano · on this phone", "Gemma 4 · on this phone" or "Gemini · cloud · creator's caption".

| Feature | Task | Android | Web |
| --- | --- | --- | --- |
| Summaries and knowledge cards | `REEL_SUMMARY`, `CARD_EXTRACT` | [`Tier2Upgrader`](extractor/src/main/kotlin/app/munin/extractor/tier2/Tier2Upgrader.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Caption translation | `TRANSLATE` | [`CaptionTranslator`](extractor/src/main/kotlin/app/munin/extractor/translate/CaptionTranslator.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Recall Challenge questions | `QUIZ` | [`RecallChallenge`](feature-reflection/src/main/kotlin/app/munin/feature/reflection/RecallChallenge.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Ask Munin, with cited answers | `QUERY_PLAN`, `ANSWER` | | [`model.ts`](web/packages/ui/src/model.ts) |
| Chat about a card | `CARD_CHAT` | | [`model.ts`](web/packages/ui/src/model.ts) |
| Mirror and weekly narratives | `MIRROR_NARRATIVE`, `WEEKLY_NARRATIVE` | | [`model.ts`](web/packages/ui/src/model.ts) |
| Sensitivity screen before the cloud | `SENSITIVITY_SCREEN` | [`HybridInference`](core-ai/src/main/kotlin/app/munin/core/ai/inference/HybridInference.kt) | [`inference.ts`](web/packages/ai/src/inference.ts) |

The Firebase AI Logic models are created in [`ModelHandles.kt`](core-ai/src/main/kotlin/app/munin/core/ai/inference/ModelHandles.kt) on Android and [`handles.ts`](web/packages/ai/src/handles.ts) on the web. App Check protects every cloud call: Play Integrity in Android release builds, a debug token in the judge build, and Fraud Defense (reCAPTCHA Enterprise) on the hosted site. The full design is in [docs/design/hybrid-ai.md](docs/design/hybrid-ai.md).

Munin's long-term goal is one memory for all short-form video. Today it goes deep on Instagram Reels and YouTube Shorts, and every platform added later feeds the same private repository and memory graph. See the [roadmap](docs/ROADMAP.md).

Munin is named for the raven of memory in Norse myth, who returns each day to tell what he saw.

## How it works

```mermaid
flowchart LR
    screen["Reels or Shorts<br/>player on screen"] --> capture["Capture<br/>read-only accessibility service"]
    capture --> gate{"Clearly a Reels<br/>or Shorts player?"}
    gate -->|no| drop["Dropped<br/>nothing is stored"]
    gate -->|yes| segment["Segment<br/>one watch span per reel"]
    segment --> extract["Extract<br/>rules + optional local model"]
    extract --> vault[("Vault<br/>encrypted database")]
    vault --> recall["Recall<br/>search"]
    vault --> mirror["Mirror<br/>viewing patterns"]
    vault --> knowledge["Knowledge and Reflect<br/>cards, pages, quiz, replay"]
```

1. **Capture.** An Android accessibility service (the API that screen readers use) receives screen updates from the Instagram and YouTube apps and nothing else. Each snapshot goes through a fail-closed check: unless it is unmistakably a Reels or Shorts player, it is discarded before any of its text is used.
2. **Segment.** A small state machine turns the stream of updates into one *watch span* per reel: how long you stayed, whether you replayed it, and a simple attention score.
3. **Extract.** The moment a span closes, deterministic rules turn it into a memory: a summary and a topic taken from the caption, structured fields for recipes and products, a sensitivity category, and a confidence score and source for every field. Later, while the phone is charging and idle, a background job can rewrite the summary with an on-device language model if one is installed. Without a model, an extractive fallback does that job.
4. **Store.** The memory, its full-text index entry, an embedding vector, graph links and card fields are written to an encrypted SQLite database (SQLCipher).
5. **Use.** Recall searches by words, by meaning, by attention and by related memories at the same time. Mirror describes your viewing habits. Knowledge groups memories into cards and creator, topic and entity pages. Reflect offers a quiz, a session replay and a week-over-week comparison.

The full picture is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Privacy by design

- **Only the player.** Munin reads the Reels and Shorts players inside Instagram and YouTube. DMs and chats, stories, comment threads, feeds, search, profiles and every other app are never captured. When it isn't sure, it captures nothing.
- **Read-only.** The accessibility service never taps, types, scrolls or acts in any app. A build task, `t3Guard`, fails the build if gesture or node-action code shows up in the source.
- **You choose what can leave.** In Sealed mode, the Android default, nothing leaves the device. In Balanced, a creator's public caption may be sent to Gemini through Firebase AI Logic, for example to translate it or when the phone has no on-device model; your searches, history and habits never are. Boost adds one more case: when no on-device engine can answer, only the typed question or the totals behind a chart are sent, never memory contents. Topics such as health or money, and every image, stay on the device in every mode. There is no account, no server of Munin's own and no analytics. Backups and diagnostic exports are shared only when you choose to export them.
- **Every request on the record.** The AI ledger writes down each request before it leaves, with the exact text, its size and its SHA-256 digest, and the request isn't sent if that record can't be written. Each answer names the engine that made it.
- **Encrypted at rest.** Memories live in a SQLCipher database whose key is wrapped by a key held in the Android Keystore.
- **You decide.** Start and stop capture, switch either app off, choose how long memories are kept, delete one memory or all of them, put the app behind biometrics or your screen lock, and export an encrypted backup.

[docs/PRIVACY.md](docs/PRIVACY.md) spells out exactly what is read, how keys are handled, and where the current limits are.

## Build and try it

Munin runs on Android 10 or newer. Use a real phone to test capture.

Clone the repository, then follow the SDK setup below:

```sh
git clone https://github.com/vighriday/munin.git
cd munin
```

**You need:**

- A JDK, version 17 or newer, to run Gradle. Every module compiles to Java 17 bytecode.
- The Android SDK with **platform 35** and **build-tools 35.0.0**. On the first build, the Android Gradle Plugin may also fetch its own default build-tools version if it is missing.
- A `local.properties` file in the repository root that points at the SDK (the file is gitignored):

  ```properties
  sdk.dir=<path to your Android SDK>
  ```

Cloud AI is optional. A build without a Firebase project runs entirely on the phone; [CONTRIBUTING.md](CONTRIBUTING.md#build-environment) lists the values that connect one.

The pinned Gradle version comes from the [wrapper](gradle/wrapper/gradle-wrapper.properties), so there is no separate Gradle installation.

**Install on a phone.** By default the APK carries native libraries for four ABIs and comes close to 200 MB. The opt-in ABI filter builds a much smaller APK for your device:

```sh
./gradlew :app:assembleDebug -Pmunin.abi=arm64-v8a
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `.\gradlew.bat` in place of `./gradlew`.

Accepted values are `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`, comma-separated for more than one. Anything else fails the build on purpose: a filter that matches no ABI would quietly produce an APK with no native libraries, and it would crash the first time it opened the database.

### First run

1. Open Munin and complete onboarding.
2. Enable Munin's accessibility service and start capture from the setup console. On Android 13 and later, Android may ask you to allow restricted settings for the sideloaded app first.
3. Watch a few Instagram Reels and return to Munin. Check Consumed for watch history and Mirror for viewing patterns, then try a word from a captured caption in Recall.
4. Leave model installation and visual capture off for this first pass. Caption-based capture works without them; OCR is still a placeholder.

Instagram capture and the vault are the hardware-validated starting point. See [Status](#status) before trying the other features.

<details>
<summary>Run the full verification gate</summary>

**Verify everything** with the one command that every change should pass:

```sh
./gradlew check compileDebugAndroidTestKotlin assembleDebug assembleRelease
```

On Windows, run `.\gradlew.bat` with the same arguments. `check` runs ktlint, detekt, the unit tests, Android lint and `t3Guard`. `compileDebugAndroidTestKotlin` compiles the instrumented tests, which neither `check` nor `assemble` touches.

</details>

<details>
<summary>Configure release signing</summary>

**Release signing.** Release builds use your key when one is configured, either in a `keystore.properties` file at the repository root (start from `keystore.properties.template`) or through environment variables:

| `keystore.properties` key | Environment variable |
| --- | --- |
| `storeFile` (relative to the repository root) | `MUNIN_STORE_FILE` |
| `storePassword` | `MUNIN_STORE_PASSWORD` |
| `keyAlias` | `MUNIN_KEY_ALIAS` |
| `keyPassword` | `MUNIN_KEY_PASSWORD` |

Each value is read from the file first and the environment second. If any value is missing, or the keystore file doesn't exist, `assembleRelease` still succeeds but signs with the debug key and prints a warning; that APK is fine for local testing and not for distribution. `scripts/generate-release-keystore.ps1` (PowerShell, needs `keytool`) creates a PKCS12 keystore together with a matching `keystore.properties`. For a PKCS12 keystore the key password must equal the store password. Keystores and `keystore.properties` are gitignored.

</details>

## Status

This is early software. "Proven on a phone" means the feature has run end to end on real hardware (one phone, Android 12). "Live" means it ran against the real Firebase project. "End-to-end tested" means browser tests drive the built web app in CI. "Unit-tested" means it builds and passes its JVM or Vitest tests but has not yet been exercised on a device.

| Area | Status | Notes |
| --- | --- | --- |
| Instagram Reels capture and the surface gate | Proven on a phone | Reels were captured; DMs, stories and comment sheets were refused on the same device. |
| Encrypted vault, Consumed and Mirror screens | Proven on a phone | Every captured reel became a stored memory, and both screens showed real data. |
| Running with no model installed | Proven on a phone | The deterministic fallbacks carried the whole run. |
| Hardware-backed key, wrong-key rejection, cascade delete | Proven on a phone | Checked by a self-test that only debug builds include. |
| YouTube Shorts capture | Unit-tested | Language-independent detection, tested against constructed fixtures; not yet proven on a phone. |
| Recall, knowledge pages, Recall Challenge, Replay, weekly view | Unit-tested | |
| Onboarding, setup console, Settings, app lock | Unit-tested | Screens are covered by Compose UI tests that run on the JVM. |
| Privacy modes and the Firebase connection | Unit-tested | Sealed is the default on Android. |
| Firebase AI Logic in the cloud, with App Check | Live | A judge-build App Check debug token was exchanged for an App Check token, and Gemini answered through Firebase AI Logic with it. The free tier sometimes answers "high demand"; Munin then falls back on the device or to the rules. |
| Web app, Ask Munin with cited answers, cards, Mirror, Challenge, Privacy | Live, end-to-end tested | Hosted at [munin-01.web.app/app](https://munin-01.web.app/app/) with Fraud Defense App Check. Playwright drives every screen with no cloud and with a stubbed cloud, and audits each for accessibility. |
| Chrome extension | Unit-tested | Capture of YouTube Shorts and Instagram Reels on the desktop sites, tested against built fixtures. |
| Firebase AI Logic on-device bridge | Unit-tested | A real SDK call reaches Munin's engine in tests. Gemini Nano itself has not yet run on supported hardware. |
| Gemma 4 on LiteRT-LM | Unit-tested | The verified, resumable download and the engine's logic are tested. The model itself has not yet run on a phone. |
| AI ledger and provenance chips | Unit-tested | Network requests are recorded before they are made, and each card names the engine that made it. |
| Delete, erase, retention sweep, backup and restore | Unit-tested | Not yet run against a real encrypted database on a phone. |
| Deferred extraction and on-device models | Unit-tested | Installing and verifying a model file is tested; loading a real model on hardware is not proven. |
| Opt-in screen reading (MediaProjection) | Partial | Frames pass the same gates and are then discarded, but OCR is a placeholder that returns no text, and the vision model has no install path yet. |
| Tablet and foldable layouts | Unit-tested | Never run on a physical tablet or foldable. |

Known issues:

- There is no update channel. If Instagram or YouTube changes its screen structure, capture stops (it fails closed) until a new build is installed.
- The Spanish translation is machine-drafted and has not had a native review.
- A wrong value on a card can be hidden, but not yet replaced with a correction.

## Documentation

| Document | What it covers |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, data flow, on-device ML, storage and encryption, observability, build conventions |
| [docs/PRIVACY.md](docs/PRIVACY.md) | What is read and what never is, encryption, your controls, known limits |
| [docs/BASELINE.md](docs/BASELINE.md) | What existed before this repository, and what has been built since |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Mastering Reels and Shorts, the long-term platform plan, the repository model and the Memory Graph |
| [docs/design/hybrid-ai.md](docs/design/hybrid-ai.md) | The consent-aware hybrid AI and web design, its delivery order, and which parts are built |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Build setup, project rules, device testing, commit style |
| [web/README.md](web/README.md) | The web app and the Chrome extension: packages, commands, how an AI request runs, the Gemma bridge, connecting a Firebase project |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | The open-source and Google components that ship with Munin, and their licenses |

## Contributing

Device testing, capture adapters, retrieval quality and privacy controls are useful places to contribute. Read [CONTRIBUTING.md](CONTRIBUTING.md) for the setup and project invariants, then [open an issue](https://github.com/vighriday/munin/issues) with a reproducible bug or a focused proposal.

The [baseline and development log](docs/BASELINE.md) distinguish the original app from work added during the Firebase #BuildHybridAI hackathon. The [hybrid AI design](docs/design/hybrid-ai.md) describes the design and marks what is built; the status table above describes how each part has been tested.

## License

Munin is licensed under the [Apache License 2.0](LICENSE).
