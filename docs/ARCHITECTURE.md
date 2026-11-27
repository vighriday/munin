# Architecture

Munin is a single-activity Android app written in Kotlin with Jetpack Compose. The code is split into 25 Gradle modules, plus an included build, `build-logic`, that holds the shared Gradle conventions. Capture, storage and search run on the phone and there is no backend of Munin's own. The app reaches two network services, each only when the user allows it: Firebase (AI Logic, App Check and Remote Config), outside Sealed mode, and Hugging Face, to download Gemma 4 when the user asks for it. A web app and a Chrome extension, in [`web/`](../web/README.md), share the same privacy policy and AI design.

A few rules shape most of the design:

- **Capture is narrow and fails closed.** Only a positively identified Reels or Shorts player is read. Anything the app can't identify is off-limits.
- **Every intelligent step has a deterministic fallback.** A missing, slow or crashing model hands over to plain code instead of breaking the pipeline.
- **One door for AI.** Every generative call goes through `HybridInference`, which asks the privacy router where the request may run, calls Firebase AI Logic in the matching inference mode, and records the request in the AI ledger before anything leaves.
- **Claims carry their evidence.** Each extracted field records its confidence and where it came from, so the UI can show how sure it is and link back to the source reel.
- **The app reports on itself.** Components publish their health and activity to an in-app diagnostics screen and to an audit trail inside the encrypted database.

## Technology

| Concern | Choice |
| --- | --- |
| Language and build | Kotlin 2.3.21, Gradle 8.14.7 (wrapper), Android Gradle Plugin 8.13.2, KSP 2.3.14 |
| SDK levels | `minSdk` 29 (Android 10); `compileSdk` and `targetSdk` 35 |
| UI | Jetpack Compose with Material 3, Navigation Compose |
| Dependency injection | Hilt |
| Storage | Room 2.8 on SQLCipher for Android 4.6; Preferences DataStore for settings |
| Background work | WorkManager, plus foreground services while capturing |
| Security | Android Keystore, AndroidX Biometric |
| Hybrid AI | Firebase AI Logic (`firebase-ai` from BoM 35.2.0, `firebase-ai-ondevice` 16.0.0-beta08) with the Gemini Developer API; Gemini Nano 4 through AICore; Gemma 4 on LiteRT-LM 0.19.1 in the same on-device slot |
| On-device ML | MediaPipe Tasks 0.10.29 (text embedder, LLM inference, image embedder) |
| Cloud (optional) | Firebase BoM 35.2.0, used only outside Sealed mode: AI Logic for cloud inference, Remote Config for the AI settings, and App Check with Play Integrity in release builds and the debug provider in debug and judge builds |
| Testing | JUnit 4, Truth, Turbine, kotlinx-coroutines-test, MockK; Robolectric for Compose UI tests on the JVM |

Every version lives in `gradle/libs.versions.toml`; no module hardcodes one.

## Modules

| Module | Role |
| --- | --- |
| `:app` | Composition root: `MuninApplication`, the single `MainActivity`, adaptive navigation, onboarding, the setup console, the biometric app lock, device-tier, battery and thermal readers, the crash recorder, and debug-only diagnostics and self-checks. |
| `:core-model` | Pure Kotlin domain types with no Android dependency: memories, watch spans, provenance, the confidence ladder, sensitivity categories, device tiers, graph types, cards. |
| `:core-common` | Small shared pieces: a result type, the error type, and clock, logger and dispatcher abstractions. |
| `:core-crypto` | Keystore key management, AES-GCM encryption, the database key provider, vault session and lock control, the app-lock gate, and the encrypted backup container. |
| `:core-database` | The Room database on SQLCipher: entities, DAOs, migrations, exported schemas, the full-text table, and a debug self-check runner. |
| `:core-datastore` | Typed settings on Preferences DataStore, including the privacy mode. |
| `:core-ui` | The Compose theme, shared components (confidence chip, source link, knowledge card) and window-size breakpoints. |
| `:core-ml` | On-device inference: the LLM ladder, the text and vision embedders, an OCR seam, the model catalog, and model provisioning. |
| `:core-testing` | Shared test fixtures and coroutine test helpers. |
| `:core-routing` | Pure Kotlin, like `:core-model`: the privacy router that decides where each AI request may run, its inputs and reason codes, and deterministic language detection. Its decisions are pinned by `shared/routing-vectors.json`, a language-neutral set of cases that every implementation of the router must pass. The TypeScript port in [`web/packages/router`](../web/packages/router/) runs the same cases. |
| `:core-ai` | Munin's connection to Firebase: the cloud app, created by hand outside Sealed mode and deleted when the user chooses Sealed, App Check (tokens fetched only on demand), the Remote Config values that tune the AI, the cloud status, and network state. It holds `HybridInference`, the single entry point for every AI task, with its model handles (one per Firebase AI Logic inference mode), task schemas, validation and repair turn, cloud budget and ledger writes. It also holds the on-device bridge: Munin's registrar fills Firebase AI Logic's on-device slot with a model that picks an engine per request, with Gemini Nano run through Google's own component, backoff while AICore is busy, and a stop at the daily quota. Where Nano can't serve a request, the same slot runs Gemma 4 on LiteRT-LM, which this module also downloads and manages. |
| `:vault` | The domain API over storage: memory, session and watch-span repositories, the ingestion queue, deletion and retention, vector indexes, the memory graph, knowledge (cards, pages, quiz facts), the revisit queue, suggestions, backup, and a consent-gated personal context API. |
| `:recorder` | The capture core: the accessibility service, surface classifier, sensitive-field guard, app resolver, adapter registry, session tracking, the capture foreground service, the boot receiver, the read-only action inventory, and debug-only redacted dumps. |
| `:recorder-adapters` | One adapter per app: Instagram Reels (by view id) and YouTube Shorts (by content description), plus a generic fallback that is deliberately inert. |
| `:recorder-projection` | The opt-in screen-reading tier: a MediaProjection foreground service, its consent flow, a power-aware frame sampler, and the frame pipeline. |
| `:segmenter` | The per-session reel state machine and attention scoring. |
| `:extractor` | Turns a closed watch span into a memory: realtime extraction, card writing, and the WorkManager workers for deferred extraction, maintenance and model provisioning. |
| `:observability` | The telemetry bus, live snapshot, persisted audit trail, JSON export, crash log, device vitals, battery budget and compute gate. |
| `:feature-home` | Home: today's briefing and recent memories, with the setup console on top. |
| `:feature-observability` | The God View diagnostics screen, and Consumed, the watch history. |
| `:feature-recall` | Recall: the search screen and the hybrid retrieval engine. |
| `:feature-knowledge` | Card, creator, topic and entity pages, the knowledge index with suggestions, and the revisit queue. |
| `:feature-reflection` | Recall Challenge (a quiz), Replay, and What Changed (a weekly comparison). |
| `:feature-mirror` | Mirror: descriptive statistics about your viewing. |
| `:feature-settings` | Settings and privacy: the privacy mode and cloud status, per-app capture, app lock, sharing consent, model install, backup and restore, retention, erase. |

### How the modules depend on each other

Feature modules depend on subsystem and core modules and never on each other. Subsystem modules depend on core modules and, where needed, on each other without cycles. Only `:app` depends on everything, because Hilt needs every module on its classpath to assemble the graph.

```mermaid
flowchart TB
    app[":app"]
    subgraph features["Feature modules"]
        fh[":feature-home"]
        fr[":feature-recall"]
        fk[":feature-knowledge"]
        fm[":feature-mirror"]
        frf[":feature-reflection"]
        fo[":feature-observability"]
        fs[":feature-settings"]
    end
    subgraph subsystems["Subsystems"]
        rec[":recorder"]
        ra[":recorder-adapters"]
        rp[":recorder-projection"]
        seg[":segmenter"]
        ext[":extractor"]
        vlt[":vault"]
        obs[":observability"]
    end
    subgraph core["Core"]
        cm[":core-model"]
        cc[":core-common"]
        cr[":core-crypto"]
        cdb[":core-database"]
        cds[":core-datastore"]
        cml[":core-ml"]
        cui[":core-ui"]
        cro[":core-routing"]
        cai[":core-ai"]
    end
    app --> features
    app --> subsystems
    features --> subsystems
    features --> core
    subsystems --> core
```

The recorder defines the hooks the capture path needs, and other modules implement them. That keeps the capture core free of storage, settings and scheduling code:

| Hook, defined in `:recorder` | Implemented in | Job |
| --- | --- | --- |
| `AdapterRegistry` | `:recorder-adapters` | Picks the adapter for an app, or none if the user switched that app off |
| `CaptureAppPolicy` | `:app` | Answers "is capture allowed for this app?" from settings |
| `RealtimeExtractionSink` | `:extractor` | Turns a closed span into a memory |
| `ExtractionScheduler` | `:extractor` | Schedules the deferred extraction job |

## From screen to memory

```mermaid
sequenceDiagram
    participant OS as Android
    participant S as MuninAccessibilityService
    participant G as Surface gate
    participant A as App adapter
    participant Seg as Segmenter
    participant V as Vault
    participant X as Realtime extractor
    participant W as WorkManager

    OS->>S: accessibility event from Instagram or YouTube
    Note over S: main thread copies visible nodes into a snapshot
    S->>S: hand the snapshot to a worker coroutine
    S->>G: classify the snapshot
    alt not a player, or a sensitive field is present
        G-->>S: denied
        Note over S: snapshot discarded
    else Reels or Shorts player
        G-->>S: REEL_PLAYER
        S->>A: observe the snapshot
        A-->>S: creator, caption, music, counts, reel key
        S->>Seg: raw events
        Seg-->>S: watch span, once the reel closes
        S->>V: save the span and queue an enrichment job
        S->>X: span closed
        X->>V: memory, index entry, vector, graph edges, card fields
        S->>W: schedule deferred extraction
    end
```

### On the main thread

`MuninAccessibilityService.onAccessibilityEvent` first maps the package to a supported app and returns at once for anything else, or when capture is stopped. Content-change events fire many times a second during playback, so they are throttled to one harvest every 300 ms, and a dropped event schedules one trailing harvest 300 ms later so the screen a burst settles on is still read; scrolls and window changes always go through.

The service then walks the active window's node tree, with limits on depth and node count, and keeps only the nodes the framework reports as visible. Instagram keeps all of its bottom-navigation tabs mounted in one window, so without this filter the off-screen inbox would appear in every reel frame. For each visible node it copies the view id, text, content description and class name into an immutable snapshot. In the same walk it notes which controls advertise actions, for the read-only action inventory. The snapshot is stamped with wall-clock time and offered to a bounded channel that drops the oldest entry when it is full.

### On the worker coroutine

A single consumer drains the channel in order and hands each input to `CapturePipeline`, a plain class with no Android in it, so every capture scenario below runs as a JVM test. While a sitting is open, the service also queues a presence check every 2 seconds. It reads only the package of the window in front, never its content: the capture app still in front keeps the reel's clock running, and anything else (another app, the notification shade, a call, or no readable window) means the player left. For each snapshot:

1. **`SurfaceClassifier`** decides what kind of screen this is. Deny rules run first and always win: comment-sheet markers, then chat and inbox markers, then story markers, then chat-shaped text, then feed markers. On YouTube, an open text-input field next to the Shorts player also counts as a comment sheet, a check that works in any language. Only when every deny rule passes does it look for positive proof of a player: on Instagram, a clips media container plus the clips author component; on YouTube, the Shorts progress bar plus a channel reference. Anything else is `UNKNOWN`, and `UNKNOWN` is denied.
2. **`SensitiveSurfaceGuard`** drops the snapshot if any field is a password field, a keyboard or a text-entry widget, or contains words such as "password", "OTP", "card number" or "CVV".
3. **Session tracking** opens and closes capture sessions. A screen refused in step 1 or 2 tells the segmenter the player left. A sitting ends once the player has been gone for 30 seconds, at the moment it was last seen, not when the next screen arrives.
4. **`AdapterRegistry`** finds the adapter for the app. It returns none when the user has switched that app off, so a disabled app is never read.
5. **The adapter** runs the same classifier again, then extracts the creator, caption, music line and visible counts. Strings shaped like private messages are rejected as captions, and if one still gets through, the whole observation is flagged and dropped.
6. **The bridge** turns the observation into raw events for the segmenter. A reel's identity comes from its creator plus a normalized caption, so churn such as relative timestamps or an expanding "more" link doesn't split one reel into several.

### Segmentation

`ReelStateMachine`, one per session, counts watch time as active time: the sum of the stretches in which the player was on screen with its clock running. Time with the player off screen is not counted, and a reel closes at the moment it was last seen. The same reel coming back within 30 seconds resumes its viewing; later than that, it is a new one. A pause stops the clock too: on a player that shows its position, once the position has not moved for 3 seconds; otherwise after 3 minutes with no event at all. A scroll only marks a possible exit, because a swipe that snaps back or a long caption being scrolled leaves the same reel on screen; the reel closes when a different reel is seen, at the moment the swipe began. A reel that leaves before 350 ms of watch time mints no span. Stopping capture, turning off the screen or disconnecting the service closes the open span with the current time, and starts a new capture generation: a snapshot harvested before that moment and still queued is dropped rather than replayed into a new sitting. On connect, a session left open by a process death is closed at its last saved reel's exit, or at its start if it saved none; the reel that was open when the process died is not recovered.

Each closed span gets a dwell bucket and an attention score:

| Dwell | Bucket |
| --- | --- |
| Up to 1 s | Skipped |
| Up to 4 s | Brief |
| Up to 15 s | Engaged |
| Over 15 s | Deep |

The attention score is a weighted sum of dwell, replays, interaction and device stillness, minus a penalty for flicking away fast, clamped to the range 0 to 1. More dwell never lowers it.

### Persisting a span

Three things happen for every closed span. Each one catches its own failures, so a problem in one can't stall capture.

1. `SpanIngestor` saves the watch span and enqueues an enrichment job in the durable ingestion queue.
2. The realtime extraction sink builds and saves the memory (next section).
3. `WorkManagerExtractionScheduler` enqueues a unique deferred job for the span.

## Extraction in two tiers

### Tier 1: realtime

Tier 1 runs straight away on the capture worker and needs no model.

- **Deduplication.** The span's content fingerprint identifies the reel. Watching it again increments the existing memory's watch count instead of creating a second memory.
- **Fields.** The first line of the caption becomes the summary and the first hashtag becomes the topic, and each is kept only if a grounding check finds it supported by the evidence. A content-type classifier then picks a typed extractor; today there are extractors for recipes and products, and everything else stays untyped.
- **Sensitivity.** A keyword classifier assigns a category (see [PRIVACY.md](PRIVACY.md#sensitivity)). The capture pipeline asks this before it stores anything: an excluded reel is saved as a span with no creator, caption or content hash, with no memory and no queued job.
- **Confidence and provenance.** Every field records its confidence, the modality it came from, the model or rule that produced it, the runner tier, the extractor version and when it was captured. Confidence falls into four bands:

| Band | Confidence | How it is treated |
| --- | --- | --- |
| High | 0.85 and above | Shown as fact |
| Medium | 0.60 to 0.85 | Shown as inferred |
| Low | 0.40 to 0.60 | Kept out of the main view, behind a disclosure |
| Suppressed | Below 0.40 | Never stored |

- **Saving.** The memory, its full-text row and the span-to-memory link are written in a single transaction. After that commit, the memory's text is embedded into the vector index, memory-graph edges are written, and any typed fields are stored as card rows.

### Tier 2: deferred

`ExtractionWorker` drains the ingestion queue in the background. WorkManager runs it when the battery is not low; work that would run Gemma in the background also waits for a charger. Before doing any work, the worker asks the compute gate whether the phone is thermally throttled or over its battery budget, and defers if so. The privacy router, not WorkManager, decides about the network: in the background with no on-device model, on a metered network, a request that could use the cloud is deferred to the next time the app is opened, so background work never spends mobile data.

The queue is built to survive process death. Claims are atomic, a job left running for 15 minutes is reclaimed, failed jobs retry with exponential backoff, and a job is dead-lettered after five attempts. One run handles at most 500 jobs and stops promptly when WorkManager tells it to.

For each job, `Tier2Upgrader` sends two tasks through `HybridInference`: `REEL_SUMMARY`, a summary built only from that memory's own evidence, and `CARD_EXTRACT`, the typed card fields. Before any model reads the caption, sensitivity is re-checked over the fuller evidence; it can only move up, and a memory that turns out to be excluded is purged rather than sent anywhere. The new summary is kept only if it passes the grounding check, and card values are scored against the creator's words. After an upgrade the memory is re-embedded and its card fields and graph entries are refreshed. Provenance records the engine, the model and the router's reasons.

Gemini Nano serves only the app in the foreground, so a job that needs Nano waits for the **catch-up**: when Munin is opened, `CatchUpQueue` runs pending jobs in the foreground, and then translates the caption of any reel that held the user's attention (rewatched, or an attention score of at least 0.7). Other non-English cards offer a Translate button instead, which keeps cloud use within the daily budget.

Tier 2 is built and unit-tested. Its cloud models have answered through Firebase AI Logic for the live project, called from a script with the judge build's App Check debug token; the whole path has not yet been proven on a phone.

## Search

`RecallSearch`, in `:feature-recall`, answers a query with four independent ranked lists and then merges them:

```mermaid
flowchart LR
    q["Query"] --> sem["Semantic<br/>vector k-nearest neighbours"]
    q --> lex["Lexical<br/>FTS4 MATCH"]
    sem --> beh["Behavioral<br/>most-attended among the text hits"]
    lex --> beh
    sem --> gr["Graph<br/>related to the top hits"]
    lex --> gr
    sem --> rrf["Reciprocal Rank Fusion"]
    lex --> rrf
    beh --> rrf
    gr --> rrf
    rrf --> out["Ranked results<br/>with the legs that matched"]
```

| Leg | What it does |
| --- | --- |
| Semantic | Cosine nearest neighbours over text vectors, keeping only finite, positive similarities. Without a model the vectors are hashed bags of words, so this leg rewards shared words; with EmbeddingGemma installed it ranks by meaning, with no code change. |
| Lexical | An FTS4 `MATCH` over summary, transcript, on-screen text and topic. Query words are stripped of operator characters and OR-ed together. FTS4 has no built-in relevance score, so this list is the matching memories in index order: it says which memories match, and the other legs and the fusion decide their order. |
| Behavioral | The reels you gave the most attention, kept only if the semantic or lexical leg already matched them, so attention can lift a match but never adds an unrelated reel. |
| Graph | Memories one hop from the strongest text hits in the Memory Graph: those that share a creator, topic, session or content node. |

The lists are merged with Reciprocal Rank Fusion: each list contributes `1 / (60 + rank)` for every result it contains. Rank fusion needs no calibration between legs, and a result found by several legs beats one found by a single leg. Each result reports which legs matched it.

## Hybrid inference

`HybridInference`, in `:core-ai`, runs every AI task in the app. Features build an `InferenceRequest` (the task, its typed prompt and a deterministic fallback) and get back an outcome that says which engine answered. A model failure never throws.

1. **Route.** `PrivacyRouter`, in `:core-routing`, decides from whose data the request carries (`CREATOR_TEXT`, `USER_AGGREGATE`, `USER_PRIVATE` or `PIXELS`), its sensitivity and language, the engines on the phone, the privacy mode and the state of the cloud. The decision is one of Firebase AI Logic's inference modes, the deterministic rules, a deferral, or a refusal, with reason codes the UI can show.
2. **Screen.** A caption in a language the keyword lexicons don't cover has unknown sensitivity, and unknown is never allowed out. If the request could use the cloud, the on-device model first runs `SENSITIVITY_SCREEN` over it.
3. **Call.** `ModelHandles` holds one Firebase AI Logic `GenerativeModel` per mode. The on-device handle is built on a Firebase app that has no cloud configuration, so it can't reach the cloud even by mistake, and it is the only handle that accepts `PrivateText`. The cloud-capable handles accept only `PublicText` or minimized text.
4. **Validate.** A structured task is decoded against its schema and checked by its own rule. A bad answer gets one repair turn with the exact problem named; a second bad answer returns the fallback.
5. **Record.** A row is written to the AI ledger before any cloud-capable call. If the write fails, nothing is sent. The daily cloud budget, set by Remote Config, is checked at the same time.

The on-device mode asks Firebase AI Logic for Gemini Nano 4 (`OnDeviceModelOption.PREVIEW`), and the bridge walks down from there to the Nano version this phone really has. Where Nano isn't available, Munin's registrar fills the SDK's on-device slot with Gemma 4, so the call and its result type stay the same. `inferenceSource` on each response tells Munin whether it ran on the device or in the cloud, and that is what the provenance chip shows.

## On-device ML

### Device tiers and model selection

`DeviceTierClassifier` puts the phone into a tier from its total RAM, the system's low-RAM flag and whether its ABI is 64-bit. It fails downward: any constraint picks the lower tier, so a phone is never handed a model too heavy for it. `ModelCatalog` maps the tier to model files:

| Tier | Rule | Generative model | Text embedder |
| --- | --- | --- | --- |
| Low | Low-RAM flag, a 32-bit ABI, or under 4,000 MB of RAM | None | None (hashed bag of words) |
| Mid | 64-bit with 4,000 to 7,999 MB | Gemma 4 E2B, `gemma-4-E2B-it.litertlm` | EmbeddingGemma, `embeddinggemma.task` |
| High | 64-bit with 8,000 MB or more | Gemma 4 E4B, `gemma-4-E4B-it.litertlm` | EmbeddingGemma, `embeddinggemma.task` |

Capture, realtime extraction and keyword search work the same on every tier. Only the depth of summaries and the quality of semantic search change.

### Getting a model onto the phone

A model reaches the phone in one of three ways:

- **Download, for Gemma 4.** Settings, under On-device AI, offers the model this phone's tier runs. `GemmaDownloadWorker` fetches it from Hugging Face at a pinned revision, in a foreground job that resumes where it stopped. It waits for Wi-Fi unless you allow mobile data, and Sealed mode allows no download. Gemini Nano, where the phone supports it, is downloaded by the system's AICore when you ask.
- **Settings, under On-device AI** (also reachable from the setup console), lists the files this phone's tier needs and lets you pick each one with the system file picker. A low-tier phone is told it needs none.
- **The staging folder.** A file placed in `Android/data/app.munin/files/model-staging/` on shared storage, for example with `adb push`, is picked up by a provisioning job that runs on each launch while battery and storage are not low.

A download is checked against its exact size and SHA-256 digest before it is moved into place. A supplied file goes through `ModelProvisioner`, which copies the bytes to a temporary `.part` file, verifies them, and atomically renames the result into the app's private `models/` folder. A file that is present but fails verification is deleted and replaced. Verification checks that the file isn't empty and, when a pin is registered for that model, its exact size and SHA-256 digest. Both Gemma 4 files are pinned, so a copy you hand over must match the published file. A small `.verified` record keeps a multi-gigabyte file from being hashed again on every launch.

### Gemma 4 on LiteRT-LM

Gemma 4 is the on-device model for phones without Gemini Nano and for background work, because AICore serves only the foreground app. `LiteRtGemmaEngine` loads the model on first use, on the GPU where it can start and on the CPU otherwise, and runs one request at a time. The vision backend loads only when a request carries an image, because it costs more memory. Memory pressure releases the model until the next request, and a model that fails to load isn't retried until its file changes.

`GemmaSlotEngine` puts Gemma into Firebase AI Logic's on-device slot. A structured request is constrained to its output class's JSON schema and decoded. An answer that doesn't parse gets one repair attempt, and a second bad answer fails the request rather than guessing.

### The fallback ladder

```mermaid
flowchart TD
    ask["Summary or embedding requested"] --> tier{"Device tier"}
    tier -->|Low| det["Deterministic rung"]
    tier -->|"Mid or High"| file{"Model file installed<br/>and verified?"}
    file -->|no| det
    file -->|yes| run["Run the model<br/>with a time limit"]
    run -->|"error, out of memory,<br/>timeout or empty result"| det
    run -->|result| model["Result labelled with<br/>the model and its tier"]
    det --> plain["Result labelled<br/>as deterministic"]
```

- **Text generation.** `LadderLlmService` tries the generative rung, MediaPipe LLM inference over the Gemma file, and falls back to `DeterministicLlmService`, an extractive summarizer that picks the most informative sentences from the evidence and never invents words. Any throwable from the model, including `OutOfMemoryError`, demotes the request to the fallback; coroutine cancellation is always passed through.
- **Text embeddings.** `GemmaEmbedder` asks EmbeddingGemma for a 768-dimension vector and keeps the first 256 dimensions, re-normalized. When the model can't answer, it produces a deterministic 256-dimension hashed bag-of-words vector instead, so the index dimension never changes. Each embedding call is limited to 8 seconds.
- **Memory pressure.** On `onTrimMemory` and `onLowMemory`, the app releases the native handles of the LLM and both embedders. They load again on next use.
- **Labels.** Every result records the rung that produced it, so a fallback summary is never presented as model output.

The provisioning and fallback logic are unit-tested, and the deterministic rungs have carried a full run on a phone. Loading a real model file on hardware has not been proven.

### The screen-reading tier

`:recorder-projection` adds a second, optional capture source that is off by default. Turning it on asks for Android's screen-capture consent each session; declining leaves it off, and a notification is shown while it runs. For each sampled frame:

1. The same surface classifier and sensitive-field guard run over the accessibility nodes captured at the same moment. Anything that isn't a clean player is dropped before any processing.
2. A brightness check spots blanked, DRM-protected surfaces and marks them unavailable instead of processing them.
3. OCR and the vision embedder run on the frame in memory.
4. Only derived data is stored: OCR lines in `media_signal` and a 512-dimension vector in `vector_embedding`. The frame itself is never stored, logged or returned.

The frame sampler respects the battery budget and backs off its cadence. Today OCR is a placeholder that returns no text (ML Kit was left out on purpose, because it brings a telemetry transport with it), the vision model file `vision_embedder.tflite` has no install path, and none of this tier has run on a phone.

## Storage and encryption

### The database

`MuninDatabase` is a Room database, currently at schema version 12, opened through SQLCipher, so the file on disk is ciphertext. Schemas for every version are exported to `core-database/schemas/`, migrations are additive, and an instrumented `MigrationTest` replays them on a device. Every connection sets:

- `foreign_keys = ON`, which Room doesn't enable by default.
- `journal_mode = WAL` and `synchronous = NORMAL`, so readers never block the single writer.
- `cipher_memory_security = ON`, so SQLCipher wipes sensitive buffers after use.

| Table | Contents |
| --- | --- |
| `memory_object` | One row per memory, with per-field provenance columns and a sensitivity category |
| `memory_object_fts` | FTS4 index over summary, transcript, on-screen text and topic |
| `watch_span` | One row per watched reel: timing, dwell bucket, attention score, creator and caption |
| `capture_session`, `capture_event` | Capture sessions (app, start, end, reel count) and capture events |
| `memory_embedding`, `vector_embedding` | Text vectors; vectors partitioned by space, including the 512-dimension vision space |
| `graph_node`, `graph_edge` | The memory graph |
| `card_field`, `field_redaction` | Typed card fields with provenance; values the user marked as wrong |
| `revisit_state` | The user's choices in the revisit queue |
| `media_signal` | Derived output of the screen-reading tier |
| `ingestion_job` | The durable queue for deferred extraction |
| `audit_log` | The audit trail |
| `ai_event` | The AI ledger: one row per AI call or network request |

Settings live separately, in Preferences DataStore.

### The AI ledger

`ai_event` records each AI call and each request Munin makes on the network. A row names the task, the route, the engine, the model, the router's reasons, the time taken and where the request went. A cloud call also stores the exact text it sent, with its size in bytes and its SHA-256 digest.

- **Recorded first.** A request is written to the ledger before it leaves. If the row can't be written, for example while the vault is locked, the request isn't made. Model downloads and Remote Config fetches already follow this rule.
- **Deletion.** Deleting a memory clears the text it sent and that text's digest. The row stays, because it is the record that something was sent. Erasing the vault removes the whole ledger.
- **Retention.** Rows for work that stayed on the phone are purged with other operational records. Rows for anything that left the phone are kept.
- **Provenance chips.** Each card field stores the runner tier and routing reasons that produced it. A card shows a chip naming the engine, such as "Gemma 4 · on this phone" or "Rules", and tapping it explains what was sent, if anything, and why it ran there.

### Keys

```mermaid
flowchart TD
    ks["Android Keystore<br/>StrongBox when available, otherwise TEE"]
    mk["Master key<br/>AES-256, non-exportable,<br/>works only while the device is unlocked"]
    dek["Database key<br/>32 random bytes,<br/>stored only in wrapped form"]
    db[("SQLCipher database")]
    mkey["Media key<br/>for encrypted blobs"]
    lk["App-lock key<br/>requires user authentication"]
    bp["Biometric prompt<br/>for the app lock"]
    ks --> mk
    ks --> mkey
    ks --> lk
    mk -->|wraps| dek
    dek -->|opens| db
    lk -->|backs| bp
```

- **Database key.** 32 random bytes, generated on first run and written to disk only after being wrapped with AES-GCM by the master key. The file is written atomically. Plaintext copies are zeroed once SQLCipher holds its own.
- **Master key.** An AES-256 key generated inside the Android Keystore that can't be exported. Generation tries StrongBox first on hardware that advertises it, then the TEE, then retries without an attestation challenge for Keystores that reject one. The key only works while the device is unlocked. The code records the security level it actually obtained (StrongBox, TEE or software) instead of assuming hardware backing, and the debug self-check verifies that it is hardware-backed.
- **Media key.** A separate Keystore key for encrypted media blobs. No capture path writes blobs today; erasing everything empties the store.
- **App-lock key.** A separate Keystore key that requires user authentication. It backs a `BiometricPrompt.CryptoObject`, so an unlock can't be faked from the UI. While the app lock is on and hasn't been satisfied, the database key can't be unwrapped.

### Locking and recovery

`VaultLockController` reacts to three situations:

- **Screen off.** The vault session zeroes its copy of the database key. The connection closes through Room's auto-close after 15 seconds without a query, which drops SQLCipher's decrypted page cache, so decrypted pages outlive a lock by up to that long. Room counts those seconds on the uptime clock, so a phone that sleeps first closes the connection shortly after it next wakes. Room reopens the connection on the next query, using a copy of the key that the database factory keeps for exactly that purpose, and every reopen is refused while the phone is locked. `RoomDatabase.close()` isn't used here: since Room 2.7 it is final, and closing the open helper underneath Room leaves its connection pool holding a dead connection.
- **App sent to the background with capture off.** The key copy is zeroed. The connection closes on the same idle timeout rather than at once, because closing it here raced with capture starting up and crashed the capture service on a real phone.
- **App sent to the background with capture on.** Nothing is locked, because the capture service is still writing.

Each lock also clears the app-lock authentication, so the next visit prompts again.

The database key is unwrapped on the first query, not when the database object is built. Hilt builds it at every process start, including a start by WorkManager while the phone is locked, when the Keystore refuses the key. `VaultGate` says whether the vault can open right now (phone unlocked, app lock satisfied, key not lost):

- **Background workers** retry while it can't.
- **The capture pipeline** drops the span it was saving, and reports the drop.
- **The audit trail** holds records in memory and writes them, in order, once it can.

A locked phone makes the unwrap fail with `VaultLockedException` and changes nothing. Key material that can't be read raises `VaultKeyLostException`. The app then opens the vault once before showing any screen, so a lost key lands on the key-recovery screen, and the vault material is reset only after the user confirms there.

Key material counts as lost when it is permanently unusable: an invalidated Keystore key, a key file that no longer decrypts, a truncated file, or a Keystore that can't generate keys. The data is already unrecoverable at that point, but nothing is deleted until a second, explicit tap on the key-recovery screen. The next open then deletes the dead key and the database and starts a fresh, empty vault, and Home says once that this happened, with a way to restore a backup. A "device locked" Keystore error is never treated as loss, because resetting would destroy a perfectly good vault.

### Search structures

- **Full-text search.** `memory_object_fts` is a Room-managed FTS4 table, written in the same transaction as its memory. It uses FTS4 because that is what the bundled SQLCipher build guarantees.
- **Vectors.** Text vectors (256 dimensions) are stored as blobs in `memory_embedding`; the screen-reading tier writes 512-dimension vision vectors to `vector_embedding`. Queries are brute-force cosine scans. They are exact, linear in the number of memories, and quick at the size of one person's collection. An approximate index could replace the scan behind the same `VectorIndex` interface.
- **Memory graph.** Each saved memory gets edges to its creator, topic, session and content fingerprint (`CREATED_BY`, `BELONGS_TO_TOPIC`, `PART_OF_SESSION`, `SAME_CONTENT_AS`). Recall walks these edges to find related memories.

### Deletion and retention

`RetentionEngine` is the one place where memories are deleted.

- **Deleting a memory** removes it in a single transaction, together with its watch spans, queued jobs, full-text row, text and vision vectors, screen-reading signals, card fields, revisit state, rejected-value records, and its node and edges in the memory graph. Any other graph node that no remaining edge reaches, such as a creator or topic only this memory had, goes with it. Its capture events go too, once the last memory from that session is gone, and the capture-session row once nothing else refers to it.
- **Erasing everything** empties the same tables, the memory graph and the capture-session list included, in one transaction and deletes the encrypted media blob files. Settings, consent choices and the audit trail are kept.
- **Retention** is off by default ("keep everything"). If you pick 30, 90 or 365 days, the daily maintenance job deletes memories captured before the cutoff through the same per-memory cascade, oldest first, 200 per batch and at most 2,000 per run. A missing or unreadable setting means "keep everything", never zero days.
- **Housekeeping.** The same daily job removes finished and dead queue jobs, and audit rows older than 30 days.

### Backups

`BackupArchive`, in `:core-crypto`, seals the export. `MemoryBackupCodec`, in `:vault`, defines what goes inside.

- **Container.** A cleartext header followed by AES-256-GCM ciphertext. The header holds the magic `MUNINBAK` (8 bytes), a version byte, the PBKDF2 iteration count (4 bytes, big-endian), a 16-byte salt and a 12-byte IV. The whole header is bound to the ciphertext as additional authenticated data, so changing the iteration count or the salt makes the file refuse to open instead of decrypting under weaker settings.
- **Key derivation.** PBKDF2-HMAC-SHA256, 210,000 iterations by default. The count travels in the header, so raising it later doesn't strand old backups.
- **Body.** A versioned, tab-separated text format whose first row names the columns. Records are read by column name, so a backup from a newer or older schema still decodes. It carries memories with their per-field provenance, and leaves out media, embeddings, the audit trail and settings.
- **Restore** merges: a memory whose id already exists is skipped, never overwritten. A wrong passphrase and a tampered file produce the same error on purpose.

## Observability

Every subsystem reports through one interface, `TelemetryBus`. Emitting is fire-and-forget and never throws back into the caller, so reporting can't break the work being reported.

```mermaid
flowchart LR
    prod["Capture, segmenter, extractor,<br/>vault, ML engines, workers"] -->|events| bus["TelemetryBus"]
    bus --> snap["Live snapshot"]
    bus --> audit[("audit_log<br/>in the encrypted database")]
    snap --> gv["God View"]
    audit --> gv
    audit --> sc["Setup console<br/>activity log"]
    audit --> ex["JSON export<br/>allowlist-redacted"]
```

- **Live snapshot.** `ObservabilityCenter` folds events into one state object: the health of each component (unknown, idle, healthy, degraded, failed or stopped), device and session identity, and counters. Components include the capture and accessibility services, the app adapters, the segmenter, the ingestion queue, extractor stages, ML engines, the vault, the key vault, the database and the workers.
- **Audit trail.** Events are appended to `audit_log`. Heartbeats update the live view but aren't stored.
- **God View.** A top-level screen showing device and session identity, live device vitals (thermal throttling, app memory, device RAM, battery, and whether capture is on, refreshed every two seconds while the screen is open), counters, the health of every component, the latest audit records, and a read-only list of the controls the current reel advertises. Its Export button writes the audit trail as JSON and passes it to the system share sheet. Attribute values go through an allowlist first, and numbers are scrubbed out of free-text messages.
- **Consumed.** The watch history, grouped by app, then session, then reel, updating live as you scroll.
- **Setup console.** The card at the top of Home shows each setup step's actual state and the recent audit records as an activity log.
- **Crash log.** An uncaught-exception handler, installed first and chained to any existing handler, keeps the last 20 crashes in app-private storage: the exception type, the message cut to 300 characters, and up to 25 stack frames. Nothing is transmitted.
- **Compute gate.** Before heavy background work, `ComputeGate` checks thermal throttling first, then a battery budget of 6% per day and 1.5% per hour, fed from measured battery drain. Either one defers the work, and the durable queue means deferring loses nothing.
- **Debug-only tools.** Debuggable builds can dump the current window's structure with every text replaced by its length and a short hash, to check the surface gate against real app layouts. They also include a self-check that confirms the Keystore key is hardware-backed, that SQLCipher rejects a wrong key, and that a cascade delete leaves no orphans, using throwaway databases so the real vault is never touched. Release builds contain neither.

## User interface

- One activity hosts a Compose navigation graph with eight top-level destinations: Home, Consumed, Recall, Knowledge, Mirror, Reflect, God View and Settings. The navigation container follows the window size: a bottom bar with four destinations and a "More" menu on phones, a navigation rail on unfolded foldables and short windows, and a permanent drawer on tablets.
- The window sets `FLAG_SECURE` for its whole lifetime, so screenshots, screen recordings and the Recents thumbnail show nothing.
- Feature view models expose their UI state as `StateFlow`.
- User-facing text lives in string resources. English is the default, Spanish ships as a machine-drafted translation, and `localeConfig` enables per-app language selection on Android 13 and later.
- Screens have Compose UI tests, including tests of their accessibility semantics, that run on the JVM under Robolectric.

## Build conventions

### Convention plugins

`build-logic` defines the plugins that modules apply instead of repeating configuration:

| Plugin id | Applied by | What it sets up |
| --- | --- | --- |
| `munin.android.application` | `:app` | Android application plugin and Kotlin, SDK levels, Java 17 target, quality gates |
| `munin.android.library` | Android library modules | Android library plugin and Kotlin, SDK levels, Java 17 target, quality gates, base test libraries |
| `munin.kotlin.library` | `:core-model`, `:core-routing` | A pure Kotlin/JVM module with quality gates and test libraries |
| `munin.android.compose` | Modules with UI | The Compose compiler plugin, the Compose BOM and core UI artifacts |
| `munin.android.hilt` | Modules that use injection | Hilt with KSP |
| `munin.android.room` | `:core-database` | Room with KSP, exporting schemas to `schemas/` |
| `munin.android.feature` | `:feature-*` modules | Library, Compose and Hilt together, plus `:core-ui`, `:core-common`, `:core-model` and navigation |

Unit tests run on the debug variant only. The release variant lacks the test activity that Compose UI tests launch into, and there is no release-only code to test.

Module build scripts reach the version catalog through a small `lib("alias")` helper, because type-safe `libs.<library>` accessors aren't bound inside build-script bodies with this Gradle setup. Plugin aliases inside `plugins {}` blocks work normally.

### Quality gates

| Gate | Tool | Configuration |
| --- | --- | --- |
| Formatting | ktlint, `ktlint_official` style, 120-character lines | `.editorconfig` |
| Static analysis | detekt 1.23.7, layered on its default rules | `config/detekt/detekt.yml` |
| Android lint | Android Gradle Plugin | |
| Unit tests | JUnit 4 on the JVM | Per module |
| No acting in other apps | `t3Guard` | Root `build.gradle.kts` |

Every gate fails the build instead of warning. One command runs them all and also compiles the instrumented tests and both APK variants:

```sh
./gradlew check compileDebugAndroidTestKotlin assembleDebug assembleRelease
```

### The `t3Guard` gate

`t3Guard` is a task registered in the root build script. It scans every Kotlin file under a `src/` directory (build output excluded), skips comment lines, and fails the build, naming the file and line, if it finds any of:

- `dispatchGesture`
- `GestureDescription`
- `performAction(AccessibilityNodeInfo.ACTION_`
- `performAction(ACTION_`
- `performAction(AccessibilityNodeInfo.AccessibilityAction.`

It runs as part of `check` and before every module's `preBuild`, so a plain `assembleDebug` can't skip it. Reading a node's `actionList`, which the action inventory does in order to describe a control, is allowed.

### Release builds

- Release builds are not minified. Keep rules are already written in `app/proguard-rules.pro`, but enabling R8 needs a device pass first: Room, SQLCipher, MediaPipe, WorkManager and the accessibility service all rely on reflection or JNI, and those failures only show up at runtime.
- When a release keystore is configured, the APK is signed with signature schemes v1, v2 and v3. Without one, the release build is debug-signed and Gradle prints a warning. Setup details are in the [README](../README.md#building).
