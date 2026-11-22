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

Munin is an Android app that turns the Instagram Reels and YouTube Shorts you spend time watching into an encrypted, searchable memory. It reads the text the player exposes, notices what held your attention, and keeps the creator, caption and extracted details together so you can revisit them later. Capture and processing run on your phone, with no account or backend.

**Early preview:** Instagram capture and the encrypted vault have been exercised on one Android 12 phone. YouTube capture, the richer recall screens and real on-device model inference still need hardware validation. [See the full status and known limits](#status).

[Build and try it](#build-and-try-it) · [How it works](#how-it-works) · [Privacy](#privacy-by-design) · [Architecture](docs/ARCHITECTURE.md) · [Contribute](#contributing)

## From watching to remembering

| What you want to do | What Munin provides |
| --- | --- |
| **Remember without saving every reel** | A read-only capture pipeline turns a completed watch span into a memory, using the creator, caption and viewing context. |
| **Find an idea again** | Recall combines full-text search, a vector index, attention signals and related memories through Reciprocal Rank Fusion. |
| **Keep the useful details** | Knowledge cards organize recipe and product fields; creator, topic and entity pages connect related memories. |
| **Understand your viewing** | Mirror describes patterns such as top creators, dwell time, replays and time of day. |
| **Revisit what you learned** | Reflect offers a fact-based quiz, a session replay and a week-over-week comparison. |
| **Know where an answer came from** | Extracted fields carry confidence and provenance so an inference can be distinguished from directly captured evidence. |

**Models are optional.** Capture and extraction work without installing a language model. The default vector fallback matches shared words; meaning-based retrieval requires an installed embedding model. Real model inference has not yet been proven on a phone.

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
- **You choose what can leave.** In Sealed mode, the default, nothing leaves the phone. In Balanced or Boost, a build connected to a Firebase project fetches Munin's AI settings from Firebase Remote Config, and nothing from your memories goes with them. There is no account, no server of Munin's own and no analytics. Backups and diagnostic exports are shared only when you choose to export them.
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

This is early software. "Proven on a phone" means the feature has run end to end on real hardware (one phone, Android 12). "Unit-tested" means it builds and passes its JVM tests but has not yet been exercised on a device.

| Area | Status | Notes |
| --- | --- | --- |
| Instagram Reels capture and the surface gate | Proven on a phone | Reels were captured; DMs, stories and comment sheets were refused on the same device. |
| Encrypted vault, Consumed and Mirror screens | Proven on a phone | Every captured reel became a stored memory, and both screens showed real data. |
| Running with no model installed | Proven on a phone | The deterministic fallbacks carried the whole run. |
| Hardware-backed key, wrong-key rejection, cascade delete | Proven on a phone | Checked by a self-test that only debug builds include. |
| YouTube Shorts capture | Unit-tested | Language-independent detection, tested against constructed fixtures; not yet proven on a phone. |
| Recall, knowledge pages, Recall Challenge, Replay, weekly view | Unit-tested | |
| Onboarding, setup console, Settings, app lock | Unit-tested | Screens are covered by Compose UI tests that run on the JVM. |
| Privacy modes and the Firebase connection | Unit-tested | Sealed is the default. Remote Config and App Check have not yet run against a live Firebase project. |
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
| [docs/design/hybrid-ai.md](docs/design/hybrid-ai.md) | The consent-aware hybrid AI and web design and its delivery order. The privacy router, the privacy modes and the Firebase foundation are built; the rest is still to come |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Build setup, project rules, device testing, commit style |
| [web/README.md](web/README.md) | The web workspace: the TypeScript privacy router and its checks |

## Contributing

Device testing, capture adapters, retrieval quality and privacy controls are useful places to contribute. Read [CONTRIBUTING.md](CONTRIBUTING.md) for the setup and project invariants, then [open an issue](https://github.com/vighriday/munin/issues) with a reproducible bug or a focused proposal.

The [baseline and development log](docs/BASELINE.md) distinguish the original app from work added during the Firebase #BuildHybridAI hackathon. The [hybrid AI design](docs/design/hybrid-ai.md) describes the next direction; the status table above describes the current implementation.

## License

Munin is licensed under the [Apache License 2.0](LICENSE).
