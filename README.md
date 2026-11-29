<a id="top"></a>

<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.svg">
  <img src="docs/assets/logo-light.svg" alt="Munin. Your scroll, remembered." width="440">
</picture>

<p><b>A private memory platform for short-form video.</b> Everything you watch becomes a searchable history, linked into a knowledge graph you can ask.<br>
Hybrid AI on Firebase AI Logic: Gemini Nano 4 on your device, Gemini in the cloud only when a privacy router allows it,<br>and every request written down before it leaves.</p>

[![CI](https://github.com/vighriday/munin/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/vighriday/munin/actions/workflows/ci.yml)
[![Demo video](https://img.shields.io/badge/demo-watch%20the%202%3A55%20video-1C41E2?style=flat-square&logo=youtube&logoColor=white)](https://youtu.be/RaivAdoIVwI)
[![Live app](https://img.shields.io/badge/live-munin--01.web.app-1C41E2?style=flat-square&logo=firebase&logoColor=white)](https://munin-01.web.app/app/)
[![Download APK](https://img.shields.io/badge/Android-download%20APK-1C41E2?style=flat-square&logo=android&logoColor=white)](https://github.com/vighriday/munin/releases/latest)
[![Chrome extension](https://img.shields.io/badge/Chrome-extension-1C41E2?style=flat-square&logo=googlechrome&logoColor=white)](https://github.com/vighriday/munin/releases/latest)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-18191B?style=flat-square)](LICENSE)

[![Firebase AI Logic](https://img.shields.io/badge/Firebase%20AI%20Logic-hybrid%20inference-FFCA28?style=flat-square&logo=firebase&logoColor=black)](#hybrid-ai-with-firebase-ai-logic)
[![Gemini Nano 4](https://img.shields.io/badge/Gemini%20Nano%204-on%20device-8E75B2?style=flat-square&logo=googlegemini&logoColor=white)](#hybrid-ai-with-firebase-ai-logic)
[![Gemma 4](https://img.shields.io/badge/Gemma%204-LiteRT--LM-4285F4?style=flat-square&logo=google&logoColor=white)](#hybrid-ai-with-firebase-ai-logic)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](gradle/libs.versions.toml)
[![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6?style=flat-square&logo=typescript&logoColor=white)](web/)
[![Open in GitHub Codespaces](https://img.shields.io/badge/Codespaces-open-181717?style=flat-square&logo=github)](https://codespaces.new/vighriday/munin?quickstart=1)

<a href="https://youtu.be/RaivAdoIVwI"><b>Demo video</b></a> ·
<a href="https://munin-01.web.app"><b>Landing page</b></a> ·
<a href="https://munin-01.web.app/app/"><b>Web app</b></a> ·
<a href="#try-it-in-five-minutes"><b>Try it</b></a> ·
<a href="#hybrid-ai-with-firebase-ai-logic"><b>How the AI works</b></a> ·
<a href="#privacy-with-proof"><b>Privacy, with proof</b></a> ·
<a href="docs/ARCHITECTURE.md"><b>Architecture</b></a> ·
<a href="#roadmap"><b>Roadmap</b></a>

</div>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hero-dark.svg">
  <img src="docs/assets/hero-light.svg" alt="A reel you watched goes to the privacy router. Your searches, history, sensitive topics and images stay on the device with Gemini Nano 4 or Gemma 4. Only a creator's public words may go to Gemini in the cloud through Firebase AI Logic, after the ledger records them." width="100%">
</picture>

<p align="center"><a href="https://youtu.be/RaivAdoIVwI"><img src="docs/assets/demo-video.jpg" alt="Munin demo video: a private memory platform for short-form video, with hybrid AI on Firebase AI Logic. Opens on YouTube." width="720"></a><br><sub><a href="https://youtu.be/RaivAdoIVwI">Watch the 2:55 demo on YouTube</a>: real screens from a OnePlus Nord and Chrome, original music.</sub></p>

> [!TIP]
> **Judging this project?** Open the [web app](https://munin-01.web.app/app/), choose **Start with the sample reels**, and ask *"What was that dal recipe?"*. Then follow [the five-minute tour](#try-it-in-five-minutes) for Android, the emulator, the Chrome extension, Codespaces and the test suites.

<details>
<summary><b>Contents</b></summary>

- [Why Munin](#why-munin)
- [Your watching, version-controlled](#your-watching-version-controlled)
- [See it](#see-it)
- [Try it in five minutes](#try-it-in-five-minutes)
- [Hybrid AI with Firebase AI Logic](#hybrid-ai-with-firebase-ai-logic)
- [Privacy, with proof](#privacy-with-proof)
- [How it works](#how-it-works)
- [Status](#status)
- [Roadmap](#roadmap)
- [Build from source](#build-from-source)
- [Documentation](#documentation)
- [Contributing, security and citation](#contributing-security-and-citation)

</details>

## Why Munin

The recipe you meant to try. The product you forgot to save. The idea you remember seeing, but can't find again.

Short videos teach us things all day, and then the feed moves on. Saving every reel doesn't work, and searching for one again rarely does. The obvious fix, sending everything you watch to an AI in the cloud, is exactly what a viewing history should never be.

Munin keeps that memory on your device. It turns the short videos you actually spent time on into an encrypted, searchable history and a memory graph you can ask questions of and learn from. When the cloud genuinely helps, for example to translate a caption, it sends only the creator's public words, only if you allow it, and it shows you exactly what left.

| | |
| --- | --- |
| **Remember without saving** | A completed watch becomes a memory with its creator, caption, topic and how much attention you gave it. |
| **Ask in your own words** | In the web app, *"What was that dal recipe?"* gets a sentence that cites the reels it came from, in any language they were in. |
| **Keep what's useful** | Recipes become ingredients and steps; products become name and price; every field shows how sure Munin is and where it came from. |
| **See your viewing** | Mirror describes your week, What Changed compares it with the last, and the Recall Challenge checks what you kept. |
| **Prove it** | Every answer names the engine that made it, and Flights lists every request that ever left the device. |

<p align="right"><a href="#top">Back to top ↑</a></p>

## Your watching, version-controlled

GitHub made code history something you can browse, question and trust. Munin does the same for short-form video: it works like a code repository for what you watch. Every short video you give your attention becomes a commit in your own private history: who made it, what it said, when you watched it and how closely. A memory graph links each one to its creator, topic, session and the things inside it, so you can search it, ask it questions and see how your watching changes.

| In a code repository | In Munin |
| --- | --- |
| Repository | Your encrypted vault |
| Commit | One video you watched, with its creator, caption, time and attention |
| History | Consumed, your full watch history |
| Blame | Every field records where it came from and how sure Munin is |
| Search | Recall and Ask, across words, meaning, attention and connections |
| Diff | What Changed, this week against the last |
| Clone | An encrypted backup you control |
| Network graph | The Memory Graph of creators, topics, sessions and things |

```mermaid
gitGraph
    commit id: "dal tadka"
    commit id: "lentejas"
    branch recipes
    commit id: "lemon butter pasta"
    checkout main
    commit id: "momo stall"
    merge recipes
    commit id: "what changed this week"
```

Today Munin goes deep on **Instagram Reels and YouTube Shorts**. Every platform added later feeds the same history and graph through its own adapter; the [roadmap](docs/ROADMAP.md) lists the platforms, the rules each must pass, and which graph relationships are written today.

<p align="right"><a href="#top">Back to top ↑</a></p>

## See it

<table>
  <tr>
    <td width="50%">
      <a href="https://munin-01.web.app"><img src="docs/assets/screens/landing.png" alt="The Munin landing page: Your scroll, remembered."></a>
      <p align="center"><sub><b>Landing page</b> · the idea, with an interactive demo</sub></p>
    </td>
    <td width="50%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screens/app-home-dark.png">
        <img src="docs/assets/screens/app-home-light.png" alt="The web app's home screen with recently watched reels.">
      </picture>
      <p align="center"><sub><b>Home</b> · 43 sample reels, encrypted in your browser</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screens/app-ask-dark.png">
        <img src="docs/assets/screens/app-ask-light.png" alt="Ask Munin answering a question about a dal recipe, citing a Hindi and a Spanish reel, with an engine chip.">
      </picture>
      <p align="center"><sub><b>Ask Munin</b> · a cited answer and the engine that made it</sub></p>
    </td>
    <td width="50%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screens/app-privacy-dark.png">
        <img src="docs/assets/screens/app-privacy-light.png" alt="The Privacy screen with the privacy modes and the Flights record.">
      </picture>
      <p align="center"><sub><b>Privacy</b> · modes, engines and Flights</sub></p>
    </td>
  </tr>
</table>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/flights-dark.svg">
  <img src="docs/assets/flights-light.svg" alt="An illustration of the Flights screen: five AI requests appear one by one; four stayed on the device and one translation left for Gemini, with its size and SHA-256 digest." width="100%">
</picture>

<p align="right"><a href="#top">Back to top ↑</a></p>

## Try it in five minutes

Pick any path. None of them needs an account, and the sample reels are written for Munin, so no third-party content is involved.

| Path | You need | Time | What you'll see |
| --- | --- | --- | --- |
| [**Web app**](#web-app) | A current browser | 1 min | Every screen on 43 sample reels, the router, the engine chips and Flights |
| [**Android phone**](#android-phone) | Android 10 or newer | 3 min | The full app, sample reels, cloud translation through App Check, on-device AI where available |
| [**Android emulator**](#android-emulator) | Android Studio | 5 min | The same app without a phone |
| [**Chrome extension**](#chrome-extension) | Chrome 138 or newer | 2 min | Munin in a side panel, capturing your own Shorts and Reels on desktop |
| [**Codespaces**](#codespaces) | A GitHub account | 4 min | The web app built from source in your browser, with the test suites one command away |
| [**From source**](#build-from-source) | JDK 17+, Android SDK, Node 24 | 15 min+ | Everything, including the full verification gate |

<details id="web-app">
<summary><b>Web app</b>, no install</summary>

1. Open **[munin-01.web.app/app](https://munin-01.web.app/app/)**, keep **Balanced** selected and choose **Start with the sample reels**. The reels are encrypted into your browser's storage.
2. In **Ask**, type *What was that dal recipe?*. The answer cites a Hindi and a Spanish reel. The chip under it names the engine: your question is your data, so it is answered on the device or by the built-in rules, never in the cloud.
3. Open the Hindi card and choose **Translate**. A caption is a creator's public words, so in Balanced mode it may go to Gemini through Firebase AI Logic.
4. Open **Privacy**, then **Flights**: the exact text that left, its size and its SHA-256 digest, recorded before it was sent.
5. Switch to **Sealed** and translate again. Nothing leaves; the on-device model or the rules answer instead.

> [!NOTE]
> On Chrome with its built-in model, on-device answers say **Gemini Nano, on this device**. Elsewhere Munin offers to install Gemma 4 (2.3 GB, WebGPU) behind the same interface; you can decline and keep using the cloud and the rules.

<details>
<summary>Optional: turn on Chrome's built-in model</summary>

In recent Chrome builds, open `chrome://flags`, enable **Prompt API for Gemini Nano** and set **Enables optimization guide on device** to *Enabled BypassPerfRequirement*, then restart Chrome. `chrome://components` shows **Optimization Guide On Device Model** once the model has downloaded. Flag names change between Chrome versions; the Chrome extension uses the built-in model without any flag from Chrome 138.

</details>
</details>

<details id="android-phone">
<summary><b>Android phone</b>, the judge APK</summary>

1. Download **`munin-judge.apk`** from the [latest release](https://github.com/vighriday/munin/releases/latest) and install it. Android may ask you to allow installs from your browser or file manager.
2. Complete onboarding and choose **Try with sample reels** to fill every screen without capturing anything.
3. In **Settings**, set the privacy mode to **Balanced**. Sealed, the default, keeps everything on the phone.
4. Open a Hindi or Spanish card and tap **Translate**. Its chip reads *Gemini · cloud · creator's caption*. In **Settings**, **See what left your phone** opens Flights with exactly what was sent.
5. Open a card about a health topic: it stays on the phone in every mode, and its chip says why.
6. On a phone with Gemini Nano 4 (a recent Pixel, for example), on-device answers name **Gemini Nano**. On other phones, **Settings → On-device AI** installs Gemma 4, and the same answers name **Gemma 4**.

The judge build is release code with an App Check debug token, so the cloud works on any phone without Play Integrity. The token is revoked after judging ends.

> [!WARNING]
> To capture your own reels, enable Munin's accessibility service from the setup console. On Android 13 and later, Android first asks you to allow restricted settings for a sideloaded app: open Munin's **App info**, then **⋮ → Allow restricted settings**.

</details>

<details id="android-emulator">
<summary><b>Android emulator</b>, no phone needed</summary>

1. In Android Studio, open **Device Manager** and create a device with an **API 35, Google APIs, x86_64** image.
2. Start it and drag `munin-judge.apk` onto the emulator window. The APK carries x86_64 libraries.
3. Follow the phone steps from step 2. Emulators have no AICore, so there is no Gemini Nano: answers come from the cloud in Balanced mode, or from the rules.

</details>

<details id="chrome-extension">
<summary><b>Chrome extension</b>, desktop capture</summary>

1. Download **`munin-extension.zip`** from the [latest release](https://github.com/vighriday/munin/releases/latest) and unzip it.
2. Open `chrome://extensions`, turn on **Developer mode**, choose **Load unpacked** and pick the unzipped folder.
3. Click the toolbar button to open the side panel, switch on YouTube or Instagram (Chrome asks for that one site), and open one of your own Shorts at `youtube.com/shorts/…`.

It installs with no site access, never runs in incognito, and reads only the Shorts and Reels players. This build has no Firebase project, so it runs on Chrome's built-in model and the rules.

</details>

<details id="codespaces">
<summary><b>Codespaces</b>, build it in the browser</summary>

[![Open in GitHub Codespaces](https://github.com/codespaces/badge.svg)](https://codespaces.new/vighriday/munin?quickstart=1)

The dev container installs Node 24 and the web workspace. When it opens:

```sh
cd web
npm run dev --workspace @munin/site   # the app at the forwarded port, under /app/
npm test                              # unit tests across the packages
npm run test:e2e                      # Playwright against the built site, cloud stubbed
```

Without Firebase values the app runs in its no-cloud mode: on-device engines and the rules.

</details>

<details>
<summary><b>What to look for</b>, a checklist</summary>

- [ ] Every answer carries a chip naming its engine: *Gemini Nano*, *Gemma 4*, *Gemini · cloud* or *rules*.
- [ ] Ask never sends your question to the cloud in Balanced mode.
- [ ] Translate sends only the caption, and Flights shows the exact text and its SHA-256 digest.
- [ ] Sealed mode sends nothing, and the app still works.
- [ ] A health or money topic stays on the device in every mode.
- [ ] With DevTools open (<kbd>F12</kbd> → Network), the only AI host is `firebasevertexai.googleapis.com`, and only after a cloud-eligible action.

</details>

<p align="right"><a href="#top">Back to top ↑</a></p>

## Hybrid AI with Firebase AI Logic

Every generative request in Munin, on Android and on the web, goes through one service, `HybridInference`, built on Firebase AI Logic. Where a request runs is decided by whose data it carries, not only by whether the device can manage it.

```mermaid
sequenceDiagram
    autonumber
    participant F as Feature<br/>card · Ask · translate
    participant H as HybridInference
    participant R as Privacy router
    participant L as AI ledger
    participant D as On device<br/>Gemini Nano 4 · Gemma 4
    participant C as Gemini in the cloud<br/>Firebase AI Logic
    F->>H: task, typed prompt, deterministic fallback
    H->>R: whose data? how sensitive? which mode? which engines?
    alt your data, a sensitive topic, an image, or Sealed mode
        R-->>H: ONLY_ON_DEVICE
        H->>D: generate (the only handle that accepts private text)
        D-->>H: answer · inferenceSource ON_DEVICE
    else a creator's public words, cloud allowed
        R-->>H: PREFER_IN_CLOUD or ONLY_IN_CLOUD
        H->>L: write the exact prompt, its size and SHA-256
        L-->>H: recorded (if not, nothing is sent)
        H->>C: generate, with an App Check token
        C-->>H: answer · inferenceSource IN_CLOUD
    else no engine and no cloud
        R-->>H: RULES
    end
    H->>H: check schema or grounding, one repair turn
    H-->>F: answer with its engine chip, or the fallback
```

**Who decides.** The privacy router is written once in Kotlin and once in TypeScript, and both must pass the same [65 shared cases](shared/routing-vectors.json).[^vectors]

| The request carries | Sealed | Balanced | Boost |
| --- | --- | --- | --- |
| Your searches, history, habits, quiz facts | Device | Device | Device; if no engine can answer, only the typed question or chart totals |
| A creator's caption, topic known to be public | Device | Device, or the cloud when it does the job better | Same as Balanced |
| A caption in a language the word lists can't check | Device | Screened on the device first, then as above | Same as Balanced |
| A sensitive or personal topic, or any image | Device | Device | Device |

**On the device, on any phone.** On Android the on-device mode asks Firebase AI Logic for Gemini Nano 4 (`OnDeviceModelOption.PREVIEW`). Most phones don't have Nano, so Munin registers its own engine in the SDK's on-device slot: Gemini Nano through AICore where it exists, and Gemma 4 on LiteRT-LM everywhere else. The feature code makes the same Firebase call either way.[^nano] On the web, Chrome's built-in model is the on-device engine, and Munin can install Gemma 4 behind the same `LanguageModel` interface.

**Checked, then shown.** Structured answers are validated against their JSON schema, summaries against the creator's own words, and Ask answers sentence by sentence against the sources they cite. A bad answer gets one repair turn; a second bad answer falls back to the rules rather than guessing.

| Feature | Task | Android | Web |
| --- | --- | --- | --- |
| Summaries and knowledge cards | `REEL_SUMMARY`, `CARD_EXTRACT` | [`Tier2Upgrader`](extractor/src/main/kotlin/app/munin/extractor/tier2/Tier2Upgrader.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Caption translation | `TRANSLATE` | [`CaptionTranslator`](extractor/src/main/kotlin/app/munin/extractor/translate/CaptionTranslator.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Recall Challenge questions | `QUIZ` | [`RecallChallenge`](feature-reflection/src/main/kotlin/app/munin/feature/reflection/RecallChallenge.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| Ask Munin, with cited answers | `QUERY_PLAN`, `ANSWER` | | [`model.ts`](web/packages/ui/src/model.ts) |
| Chat about a card | `CARD_CHAT` | | [`model.ts`](web/packages/ui/src/model.ts) |
| Mirror and weekly narratives | `MIRROR_NARRATIVE`, `WEEKLY_NARRATIVE` | [`MirrorNarrator`](feature-mirror/src/main/kotlin/app/munin/feature/mirror/MirrorNarrator.kt), [`WeeklyNarrator`](feature-reflection/src/main/kotlin/app/munin/feature/reflection/weekly/WeeklyNarrator.kt) | [`model.ts`](web/packages/ui/src/model.ts) |
| What you've learned about a topic | `TOPIC_DIGEST` | [`TopicDigester`](feature-knowledge/src/main/kotlin/app/munin/feature/knowledge/topic/TopicDigester.kt) | |
| Sensitivity screen before the cloud | `SENSITIVITY_SCREEN` | [`HybridInference`](core-ai/src/main/kotlin/app/munin/core/ai/inference/HybridInference.kt) | [`inference.ts`](web/packages/ai/src/inference.ts) |

The Firebase AI Logic models are created in [`ModelHandles.kt`](core-ai/src/main/kotlin/app/munin/core/ai/inference/ModelHandles.kt) on Android and [`handles.ts`](web/packages/ai/src/handles.ts) on the web.

| Firebase product | How Munin uses it |
| --- | --- |
| **AI Logic** | All generative AI, in all four inference modes, with the Gemini Developer API |
| **App Check** | Every cloud call: Play Integrity in Android release builds, a debug token in the judge build, Fraud Defense (reCAPTCHA Enterprise) on the hosted site |
| **Remote Config** | The cloud model names, the daily cloud budget and the cloud switch, fetched only outside Sealed mode |
| **Hosting** | The landing page and the web app, under a strict Content-Security-Policy |

<p align="right"><a href="#top">Back to top ↑</a></p>

## Privacy, with proof

Each promise below is enforced in code and pinned by a test you can run.

| Promise | How it is enforced | Proof |
| --- | --- | --- |
| Your data never reaches a cloud-capable model | Prompts are typed `PrivateText` or `PublicText`; only the on-device handle accepts private text, so the wrong call doesn't compile | [`HybridInferenceTest`](core-ai/src/test/kotlin/app/munin/core/ai/inference/HybridInferenceTest.kt), [`NoDirectModelCallsTest`](core-ai/src/test/kotlin/app/munin/core/ai/NoDirectModelCallsTest.kt) |
| One policy on both platforms | The Kotlin and TypeScript routers run the same cases | [`RoutingVectorsTest`](core-routing/src/test/kotlin/app/munin/core/routing/RoutingVectorsTest.kt), [`vectors.test.ts`](web/packages/router/test/vectors.test.ts) |
| Recorded before it leaves | The ledger row is written first; if it can't be, the request isn't made | [`HybridLedgerTest`](core-ai/src/test/kotlin/app/munin/core/ai/inference/HybridLedgerTest.kt), [`GemmaDownloadLedgerTest`](core-ai/src/test/kotlin/app/munin/core/ai/ondevice/GemmaDownloadLedgerTest.kt) |
| Sensitive topics stay home, in four languages | English, Hindi, Hinglish and Spanish word lists, then an on-device screen | [`sensitivity-vectors.json`](shared/sensitivity-vectors.json), [`SensitivityVectorsTest`](extractor/src/test/kotlin/app/munin/extractor/classify/SensitivityVectorsTest.kt), [`sensitivity-vectors.test.ts`](web/packages/ai/test/sensitivity-vectors.test.ts) |
| Only the player is read | A deny-first gate refuses chats, comments, stories, feeds and text fields before reading anything | [`SensitiveSurfaceGuardTest`](recorder/src/test/kotlin/app/munin/recorder/internal/SensitiveSurfaceGuardTest.kt), [`CaptionGateTableTest`](recorder/src/test/kotlin/app/munin/recorder/CaptionGateTableTest.kt) |
| Capture never acts | A build task fails on any gesture or node-action code | [`t3Guard`](build.gradle.kts) |
| Answers say only what their sources say | Every cited sentence must share words and numbers with its source | [`memory.test.ts`](web/packages/memory/test/memory.test.ts), [`CitationVerifierTest`](extractor/src/test/kotlin/app/munin/extractor/guard/CitationVerifierTest.kt) |
| No cloud means nothing leaves | The whole web app runs with no cloud and no model, and the test fails on any outside request | [`no-cloud.spec.ts`](web/apps/site/e2e/no-cloud.spec.ts) |

> [!IMPORTANT]
> On Android, **Sealed** is the default: nothing is contacted until you choose Balanced or Boost. There is no account, no server of Munin's own and no analytics. Memories live in a SQLCipher database whose key is held by the Android Keystore. You can stop capture, switch either app off, choose how long memories are kept, delete one memory or all of them, lock the app with biometrics and export an encrypted backup. [docs/PRIVACY.md](docs/PRIVACY.md) lists every request the app can make, per mode.

<p align="right"><a href="#top">Back to top ↑</a></p>

## How it works

```mermaid
flowchart LR
    subgraph android["Android"]
        direction TB
        cap["Capture<br/>read-only accessibility"] --> seg["Segment<br/>one watch span per reel"]
        seg --> ext["Extract<br/>rules first"]
        ext --> vault[("Encrypted vault<br/>SQLCipher + Keystore")]
    end
    subgraph web["Web and Chrome"]
        direction TB
        ecap["Extension capture"] --> idb[("Encrypted IndexedDB")]
    end
    vault --> hi["HybridInference"]
    idb --> hi
    hi --> router{"Privacy router"}
    router -->|private| dev["On device<br/>Gemini Nano 4 · Gemma 4 · Chrome model"]
    router -->|public words, allowed| cloud["Gemini<br/>Firebase AI Logic"]
    hi --> ledger[("AI ledger")]
    classDef stay fill:#1C41E2,stroke:#1C41E2,color:#FFFFFF
    classDef leave fill:#A84B05,stroke:#A84B05,color:#FFFFFF
    class dev stay
    class cloud leave
```

1. **Capture.** On Android, an accessibility service (the API screen readers use) receives screen updates from Instagram and YouTube only. A fail-closed gate discards anything that isn't unmistakably a Reels or Shorts player before its text is used. In Chrome, the extension does the same on the desktop Shorts and Reels pages.
2. **Segment.** A state machine turns the stream into one *watch span* per reel: how long it was really on screen and playing, replays, and an attention score.
3. **Extract.** Deterministic rules turn a closed span into a memory at once. Later, `HybridInference` upgrades its summary and card through Firebase AI Logic, where the router allows.
4. **Store.** Memories, a full-text index, vectors, graph links and card fields go into the encrypted database.
5. **Use.** Recall fuses word, meaning, attention and graph search; Knowledge groups cards and pages; Mirror and Reflect turn your viewing into something you can look back on.

<details>
<summary><b>The life of a reel</b>, as the capture pipeline sees it</summary>

```mermaid
stateDiagram-v2
    [*] --> Screen
    Screen --> Refused: chat, comments, story, feed, text field, or unsure
    Screen --> Player: two independent signals prove a Reels or Shorts player
    Player --> Watching: on screen and playing
    Watching --> Paused: paused, locked, or another app
    Paused --> Watching: back on the reel
    Watching --> Closed: swiped to the next reel
    Closed --> Memory: sensitivity checked, then stored
    Closed --> Discarded: excluded topic
    Refused --> [*]
    Memory --> [*]
    Discarded --> [*]
```

</details>

The full picture, module by module, is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

<p align="right"><a href="#top">Back to top ↑</a></p>

## Status

"Proven on a phone" means the feature ran end to end on real hardware. "Live" means it ran against the real Firebase project. "End-to-end tested" means browser tests drive the built web app in CI. "Unit-tested" means it builds and passes its JVM or Vitest tests.

| Area | Status | Notes |
| --- | --- | --- |
| Instagram Reels capture and the surface gate | Proven on a phone | Reels captured; DMs, stories and comment sheets refused on the same device |
| Encrypted vault, Consumed and Mirror | Proven on a phone | Every captured reel became a stored memory |
| Running with no model installed | Proven on a phone | The deterministic fallbacks carried the whole run |
| Firebase AI Logic in the cloud, with App Check | Live | A judge-build debug token was exchanged for an App Check token, and Gemini answered through AI Logic |
| Web app: Ask with cited answers, cards, Mirror, Challenge, Privacy | Live, end-to-end tested | Playwright drives every screen with no cloud and with a stubbed cloud, with accessibility audits |
| Landing page | Live | [munin-01.web.app](https://munin-01.web.app) |
| Hybrid inference, router, ledger, provenance chips | Unit-tested | Shared routing cases on both platforms |
| Gemini Nano 4 and Gemma 4 on device | Unit-tested | The Firebase on-device slot is exercised in tests; device runs are in progress |
| YouTube Shorts capture, reel identity, watch time | Unit-tested | Language-independent; tested against built fixtures |
| Chrome extension | Unit-tested | Capture on the desktop Shorts and Reels pages |
| Onboarding, setup console, Settings, app lock | Unit-tested | Compose UI tests on the JVM |
| Delete, erase, retention, backup and restore | Unit-tested | |
| Tablet and foldable layouts | Unit-tested | Not yet run on a physical tablet or foldable |

**Known limits.** If Instagram or YouTube changes its screens, capture stops (it fails closed) until a new build ships. The Spanish translation is machine-drafted. A wrong card value can be hidden but not yet corrected.

<p align="right"><a href="#top">Back to top ↑</a></p>

## Roadmap

```mermaid
timeline
    title Munin
    section Built for BuildHybridAI
        Hybrid AI : Gemini Nano 4 and Gemma 4 through Firebase AI Logic : Privacy router and ledger on both platforms
        Platforms : Android app : Web app on Firebase Hosting : Chrome extension
        Capture : True watch time : Reel identity : Sensitivity in four languages
    section Next
        Memory Graph v2 : Music, counts and every relationship the data supports : A graph view
        Repository views : Activity calendar : Topic digests
        Shared cards : Firebase Authentication and Firestore
    section Later
        More platforms : LinkedIn video, Facebook Reels, Snapchat Spotlight
        One video, every app : Reposts recognized across platforms
```

- [x] Every AI feature on Firebase AI Logic, with Gemini Nano 4 first and Gemma 4 where Nano isn't available
- [x] One privacy policy in Kotlin and TypeScript, pinned by shared cases
- [x] An AI ledger that records every request before it leaves
- [x] Android app, hosted web app and Chrome extension
- [ ] Memory Graph v2 and its graph view
- [ ] Activity calendar and topic digests
- [ ] Shared cards that open on the web
- [ ] More short-video platforms through the same adapters, router and vault

The full plan, including what every new platform must pass, is in [docs/ROADMAP.md](docs/ROADMAP.md).

<p align="right"><a href="#top">Back to top ↑</a></p>

## Build from source

<details>
<summary><b>Android</b></summary>

You need a JDK 17 or newer, the Android SDK with **platform 35** and **build-tools 35.0.0**, and a `local.properties` file at the repository root (it is gitignored):

```properties
sdk.dir=<path to your Android SDK>
```

```sh
git clone https://github.com/vighriday/munin.git
cd munin
./gradlew :app:assembleDebug -Pmunin.abi=arm64-v8a
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `.\gradlew.bat`. Without `-Pmunin.abi` the APK carries four ABIs and comes close to 200 MB; accepted values are `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`, and anything else fails the build on purpose, because a filter that matches no ABI would produce an APK with no native libraries. Cloud AI is optional: a build without a Firebase project runs entirely on the phone, and [CONTRIBUTING.md](CONTRIBUTING.md#build-environment) lists the values that connect one.

**First run.** Complete onboarding, then either choose **Try with sample reels**, or enable the accessibility service and start capture from the setup console, watch a few Reels, and come back.

**The full gate**, the one every change must pass:

```sh
./gradlew check compileDebugAndroidTestKotlin assembleDebug assembleRelease
```

`check` runs ktlint, detekt, the unit tests, Android lint and `t3Guard`. `compileDebugAndroidTestKotlin` compiles the instrumented tests, which neither `check` nor `assemble` touches.

<details>
<summary>Release signing</summary>

Release builds use your key when one is configured, in a `keystore.properties` file at the repository root (start from `keystore.properties.template`) or through environment variables:

| `keystore.properties` key | Environment variable |
| --- | --- |
| `storeFile` (relative to the repository root) | `MUNIN_STORE_FILE` |
| `storePassword` | `MUNIN_STORE_PASSWORD` |
| `keyAlias` | `MUNIN_KEY_ALIAS` |
| `keyPassword` | `MUNIN_KEY_PASSWORD` |

Each value is read from the file first and the environment second. If any value is missing, `assembleRelease` signs with the debug key and prints a warning; that APK is fine for local testing and not for distribution. `scripts/generate-release-keystore.ps1` creates a PKCS12 keystore with a matching `keystore.properties`. Keystores and `keystore.properties` are gitignored.

</details>
</details>

<details>
<summary><b>Web app and Chrome extension</b></summary>

You need Node 24.15 or newer within 24.x, or Node 26.

```sh
cd web
npm ci
npm run dev --workspace @munin/site   # the app at http://localhost:5173/app/
npm run build                         # the site, and the extension in apps/extension/dist
npm run lint && npm run typecheck && npm test
npx playwright install chromium && npm run test:e2e
```

Connecting a Firebase project, the Gemma bridge and the extension's permissions are described in [web/README.md](web/README.md).

</details>

<p align="right"><a href="#top">Back to top ↑</a></p>

## Documentation

| Document | What it covers |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, data flow, hybrid inference, on-device ML, storage and encryption, observability, build conventions |
| [docs/PRIVACY.md](docs/PRIVACY.md) | What is read and what never is, what may leave and when, encryption, your controls, known limits |
| [docs/design/hybrid-ai.md](docs/design/hybrid-ai.md) | The consent-aware hybrid AI design, its delivery order, and which parts are built |
| [docs/ROADMAP.md](docs/ROADMAP.md) | All short-form video: depth on Reels and Shorts first, the platform plan, the repository model and the Memory Graph |
| [docs/BASELINE.md](docs/BASELINE.md) | What existed before this repository, and every pull request since |
| [web/README.md](web/README.md) | The web app and the Chrome extension: packages, commands, the Gemma bridge, connecting Firebase |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Build setup, project rules, device testing, commit style |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | The open-source and Google components that ship with Munin, and their licenses |

## Contributing, security and citation

Device testing, capture adapters, retrieval quality and privacy controls are the most useful places to help. Read [CONTRIBUTING.md](CONTRIBUTING.md), then [open an issue](https://github.com/vighriday/munin/issues/new/choose) with a reproducible bug or a focused proposal. Please report security problems privately, as described in [SECURITY.md](SECURITY.md). To cite Munin, use the **Cite this repository** button, which reads [CITATION.cff](CITATION.cff).

Munin started from an earlier private Android project by the same author, imported as the repository's first commit. Everything since, including all of the Firebase work, was built during the Firebase #BuildHybridAI hackathon; [docs/BASELINE.md](docs/BASELINE.md) separates the two.

Munin is named for the raven of memory in Norse myth, who flies out each day and comes back with what it saw. It is licensed under the [Apache License 2.0](LICENSE).

[^vectors]: [`shared/routing-vectors.json`](shared/routing-vectors.json) is a language-neutral list of requests and the decision each must get. [`RoutingVectorsTest`](core-routing/src/test/kotlin/app/munin/core/routing/RoutingVectorsTest.kt) runs it against the Kotlin router and [`vectors.test.ts`](web/packages/router/test/vectors.test.ts) against the TypeScript one, so a policy change has to go into both.
[^nano]: Gemini Nano 4 runs through AICore on supported phones, and AICore serves only the app in the foreground, so background work waits for the app to be opened or runs on Gemma 4 while the phone charges.

<p align="right"><a href="#top">Back to top ↑</a></p>
