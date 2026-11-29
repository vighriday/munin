# Baseline and hackathon work

This page records which parts of Munin existed before this repository was created, and what has been built since.

## The baseline

The repository's first commit, [`8c85610`](https://github.com/vighriday/munin/commit/8c856104541f764bb6b532dfd6d358b3a3703cee), imports code written between July and September 2026 in an earlier private project by the same author. It was brought over under the new name, Munin, with mechanical changes only:

- package, class, build-plugin, resource and identifier names were renamed;
- code comments that pointed at documents which weren't carried over were removed or rewritten in plain words;
- test fixtures that held real account handles or messages now use synthetic values of the same shape.

None of these changes alter how the app behaves. Everything in that commit predates this repository; every later commit is new work.

## What the baseline contains

### Capture

- A read-only accessibility service limited to the Instagram and YouTube apps.
- A fail-closed surface classifier that denies comment sheets, chats and inboxes, stories, chat-shaped text and feeds before it will accept positive proof of a Reels or Shorts player.
- A guard that skips any window with password, one-time-code, payment-card or text-entry fields.
- Adapters for Instagram Reels (by view id) and YouTube Shorts (by content description, independent of UI language), plus a generic fallback that is deliberately disabled.
- Per-app capture switches enforced inside the capture path, a foreground capture service with a notification, and resume-after-reboot only when capture was already on.
- An opt-in screen-reading tier (MediaProjection) that keeps only derived data. Its OCR step is still a placeholder.

### Segmentation

- A per-session reel state machine that confirms, times and closes each reel, with dwell buckets and a transparent attention score.

### Extraction

- Realtime, deterministic extraction: a caption-based summary and topic behind a grounding check, content-type classification, typed extractors for recipes and products, a keyword sensitivity classifier, and per-field confidence and provenance.
- Deduplication by content fingerprint, so watching a reel again updates one memory.
- A deferred worker that upgrades summaries through an LLM ladder with a deterministic fallback, behind thermal and battery checks.
- Device tiering, a model catalog, and offline model installation with integrity checking.

### Vault

- A Room database on SQLCipher (schema version 11) with a Keystore-wrapped key, full-text search, text and vision vector indexes, a memory graph and a crash-safe ingestion queue.
- Deleting a single memory, erasing everything, and an optional retention window.

### Recall search

- Four-leg hybrid retrieval (semantic, lexical, behavioral and graph) merged with Reciprocal Rank Fusion.

### Mirror

- Descriptive viewing statistics: top creators, an hour-of-day pattern and peak hour, the dwell distribution, replay rate, late-night share, the split between apps, runs of reels from the same creator, and the share of watched reels that became memories.

### Knowledge surfaces

- Cards with confidence chips and links back to the source reel, where any value can be marked as wrong.
- Creator, topic and entity pages, a knowledge index with suggestions, and a revisit queue.

### Reflection surfaces

- Recall Challenge, a quiz built only from high-confidence facts, with real values from other memories as the wrong answers.
- Replay, which steps through a session's reels with their extracted text.
- What Changed, a week-over-week comparison.

### Settings and privacy controls

- Start and stop capture, per-app switches, a biometric app lock, retention, erase everything, on-device model install, and a consent switch for on-device sharing.
- Onboarding, including help with Android's restricted-settings prompt for sideloaded apps, and a setup console that shows what is switched on and what the app has just done.

### Backup and restore

- Passphrase-encrypted export (PBKDF2-HMAC-SHA256 and AES-256-GCM, with an authenticated header) and merge-only restore.

### Observability

- A telemetry bus, a live health snapshot and an audit trail stored in the encrypted database.
- The God View diagnostics screen, the Consumed watch history, allowlist-redacted JSON export, a local crash log, and debug-only structure dumps and self-checks.

### Platform and build

- Adaptive navigation for phones, foldables and tablets; English plus a machine-drafted Spanish translation; Compose UI tests that run on the JVM.
- Gradle convention plugins, ktlint, detekt, Android lint, the `t3Guard` build gate, and a release signing configuration.

What has and hasn't been proven on a real phone is listed in the status table in the [README](../README.md#status).

## Built during the Firebase #BuildHybridAI hackathon

Work added after the baseline, oldest first.

| Date | Change | PR |
| --- | --- | --- |
| 2026-11-18 | CI runs the full verification gate; debug APKs are uploaded only from `main`, for three days | [#1](https://github.com/vighriday/munin/pull/1) |
| 2026-11-18 | Apache-2.0 license, README, and architecture, privacy, baseline and contributing docs | [#2](https://github.com/vighriday/munin/pull/2) |
| 2026-11-18 | Raven launcher icon, with a monochrome layer for themed icons | [#3](https://github.com/vighriday/munin/pull/3) |
| 2026-11-18 | Ignore rules cover PKCS12 keystores and VS Code settings | [#4](https://github.com/vighriday/munin/pull/4) |
| 2026-11-18 | Hybrid AI design: privacy router, Firebase AI Logic on-device bridge, ledger, web platform and delivery order | [#5](https://github.com/vighriday/munin/pull/5) |
| 2026-11-18 | Toolchain: Kotlin 2.3.21, KSP 2.3.14, AGP 8.13.2, Gradle 8.14.7, Hilt 2.58, Room 2.8.5 | [#6](https://github.com/vighriday/munin/pull/6) |
| 2026-11-19 | Vault safety: a locked phone can no longer wipe the vault; key loss asks before a fresh vault; delete and erase remove graph, session and job rows | [#7](https://github.com/vighriday/munin/pull/7) |
| 2026-11-19 | Privacy router: Sealed, Balanced and Boost decide where each AI request may run, pinned by 65 shared cases; sensitivity word lists add Hindi, Hinglish and Spanish | [#8](https://github.com/vighriday/munin/pull/8) |
| 2026-11-19 | Firebase foundation: Sealed, Balanced and Boost privacy modes in Settings; Firebase started by hand only outside Sealed mode, with App Check and Remote Config; a judge build type | [#11](https://github.com/vighriday/munin/pull/11) |
| 2026-11-19 | Web workspace: the privacy router ported to TypeScript, held to the same 65 shared cases and an exhaustive invariants sweep; CI checks it on every pull request | [#10](https://github.com/vighriday/munin/pull/10) |
| 2026-11-19 | Repository overview: raven-branded header, product positioning, feature guide, first-run walkthrough and GitHub description and topics | [#9](https://github.com/vighriday/munin/pull/9) |
| 2026-11-22 | On-device bridge: Munin's engine fills Firebase AI Logic's on-device slot; Gemini Nano runs through Google's component with backoff, quota and foreground rules; its status and download are in Settings | [#13](https://github.com/vighriday/munin/pull/13) |
| 2026-11-22 | Gemma 4 E2B and E4B on LiteRT-LM as the on-device engine where Gemini Nano isn't available, with a verified, resumable download managed from Settings | [#14](https://github.com/vighriday/munin/pull/14) |
| 2026-11-22 | AI ledger: an encrypted record of AI work and every network request, written before a request leaves; each card field keeps its engine, and cards show a provenance chip that explains where they ran | [#16](https://github.com/vighriday/munin/pull/16) |
| 2026-11-22 | Web AI layer: Firebase AI Logic in the browser, a local Gemma bridge, prompts shared with Android, and a fetch guard that records every request before it leaves | [#12](https://github.com/vighriday/munin/pull/12) |
| 2026-11-22 | Web app: encrypted memory, the Munin screens and the hosted site, covered by 559 unit tests and 54 browser tests against a stubbed cloud | [#15](https://github.com/vighriday/munin/pull/15) |
| 2026-11-23 | Roadmap: every short-form platform with the rules each must pass, Munin as a repository for what you watch, and the Memory Graph work still to come | [#17](https://github.com/vighriday/munin/pull/17) |
| 2026-11-23 | Privacy: wider sensitivity word lists on Android and web, checked by 31 shared cases; AI requests whose body cannot be recorded are refused; Balanced mode now says plainly that Gemini can see the reels whose captions it receives | [#18](https://github.com/vighriday/munin/pull/18) |
| 2026-11-23 | Focus: the roadmap now goes deep on Instagram Reels and YouTube Shorts first, and the design records the Official Rules, including Gemini Nano 4 as the on-device target | [#19](https://github.com/vighriday/munin/pull/19) |
| 2026-11-24 | Web design: the web app moves to its final typefaces and colours, in light and neutral dark, with blue reserved for what stayed on the device and amber for what left it | [#20](https://github.com/vighriday/munin/pull/20) |
| 2026-11-24 | Hybrid inference: one Android service routes each AI task through the privacy router and Firebase AI Logic, asks for Gemini Nano 4 first, then the stable model, Gemma 4, Gemini or built-in rules, and records every request before it leaves. Features move onto it next | [#21](https://github.com/vighriday/munin/pull/21) |
| 2026-11-24 | Chrome extension: Munin in a side panel that captures YouTube Shorts and Instagram Reels on desktop, read-only and off until each site is granted, with ads skipped and sensitivity checked before anything is stored | [#23](https://github.com/vighriday/munin/pull/23) |
| 2026-11-24 | Capture reliability and privacy: the vault survives every lock, capture returns after a restart and is never invisible, switched-off apps are not read, other windows are refused, and excluded reels store no content | [#22](https://github.com/vighriday/munin/pull/22) |
| 2026-11-26 | AI features on Firebase AI Logic: Tier-2 summaries and cards, caption translation, the Recall quiz and a foreground catch-up all run through hybrid inference with true provenance, and a test keeps any feature from calling a model directly | [#24](https://github.com/vighriday/munin/pull/24) |
| 2026-11-26 | Cloud setup: Firebase project, App Check with Fraud Defense on the hosted site and a debug token for judge builds, and the web app live on Firebase Hosting | [#25](https://github.com/vighriday/munin/pull/25) |
| 2026-11-26 | Watch time: capture counts only the time a reel is on screen and playing, a peek or pause no longer ends or splits a reel, stale input after Stop is dropped, and sessions left open by a crash are closed | [#26](https://github.com/vighriday/munin/pull/26) |
| 2026-11-27 | Web fact guards: model quizzes must reproduce the stored answer, and translations reject added, missing or reordered numeric tokens; regression cases cover quantities, signs, fractions, currencies and unit case | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Windows verification: shorten a vault-lock test method name so Robolectric's temporary SQLite journal path fits the native path limit; all six lock/reopen assertions remain unchanged and pass | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Capture: chat status labels match whole tokens rather than substrings of public captions or usernames; regression tests retain standalone-status refusal and structural deny-first behavior | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Android navigation: Home's recent memories and Recall results open their selected memory card through the app's existing destination, covered by accessible row-click regression tests | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Recall: attention boosts only memories already matched by text retrieval, and zero, negative or non-finite vector similarities are excluded; ranking, embedding provenance and calibration remain separate work | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Recall privacy: explicitly document selected card detail as part of the typed-search sensitivity exception, with a regression proving a sensitive result opens only after the user's selection | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Web toolchain: align package engines, contributor instructions and CI on Node 24 so the locked Firebase and DOM test dependencies run on a supported runtime; dependency versions stay fixed | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Android cards: an initial storage-read failure has a distinct localized error and explicit retry; retries deduplicate pending reads, cancellation stays cancellation, and a delayed read cannot revive a deleted card | [#27](https://github.com/vighriday/munin/pull/27) |
| 2026-11-27 | Answer grounding: an Ask Munin answer is shown only when each cited sentence is supported by its sources, across languages, and every number it states appears in them | [#28](https://github.com/vighriday/munin/pull/28) |
| 2026-11-28 | Capture identity: the reel on screen is decided by pager moves, so captionless reels and shared opening lines no longer merge and a late caption no longer splits a reel; captions lock after two seconds and only grow into the text behind "more"; the gate stops refusing ordinary captions in English, Hindi and Spanish while every refusal fixture still refuses | [#29](https://github.com/vighriday/munin/pull/29) |
| 2026-11-28 | Landing page: munin-01.web.app opens on a page that explains Munin with an interactive sample-reel demo and links to the app, the APK, the extension and the source; the web app moves to /app/, with its router, service worker and tests following the new base | [#30](https://github.com/vighriday/munin/pull/30) |
| 2026-11-28 | Hosted site: /app/ no longer redirects to itself, and the landing page's navigation bar and hero open the web app directly | [#32](https://github.com/vighriday/munin/pull/32) |
| 2026-11-28 | Android design: the app takes Munin's typefaces and colour system in light and neutral dark, with blue only for what stayed on the phone and amber only for what left it; every screen uses Munin's own top bar, panels and buttons, and key screens can be rendered to PNG with Roborazzi | [#31](https://github.com/vighriday/munin/pull/31) |
| 2026-11-28 | Landing page: the Chrome extension downloads straight from munin-01.web.app with its install steps, and the page leads with Munin as a private memory platform for short-form video | [#33](https://github.com/vighriday/munin/pull/33) |
| 2026-11-28 | Docs: the README is rebuilt around trying Munin and proving its privacy, with a theme-aware logo, animated router and Flights diagrams, live screenshots, six ways to try it and every privacy promise linked to its test; architecture and privacy docs describe hybrid inference and what may leave per mode; third-party notices, font licenses in the web builds, a Codespaces dev container, a citation file and a security policy | [#34](https://github.com/vighriday/munin/pull/34) |
| 2026-11-28 | Sample reels: the last onboarding step and Settings offer "Try with sample reels", which loads 43 synthetic reels through the capture pipeline itself (spans, memories, vectors, graph edges, cards and Tier-2 jobs) without duplicates; a Sample chip marks them on every surface and Settings removes them all through the same cascade a delete takes | [#35](https://github.com/vighriday/munin/pull/35) |
| 2026-11-29 | Android completeness: Settings opens Flights, which reads the AI ledger back with the exact text, size and SHA-256 of every request that left; Mirror, What Changed and topic pages gain written narratives and digests through hybrid inference, used only when their numbers match the totals; Replay opens from Consumed and from a card's source; Security can allow screenshots and screen recording; the setup console stops offering screen reading, which can't read anything yet; Recall's lexical leg ranks by match count | [#36](https://github.com/vighriday/munin/pull/36) |
| 2026-11-29 | Docs and screenshots: the setup screenshots render again with -Pmunin.screenshots, and the docs say Ask Munin is in the web app and link the Android narrators and topic digester | [#37](https://github.com/vighriday/munin/pull/37) |
| 2026-11-29 | Test fix: the sample reels view model test builds its subject after the test Main dispatcher is in place, so main's CI no longer hangs on it intermittently | [#38](https://github.com/vighriday/munin/pull/38) |
| 2026-11-29 | Real-phone fixes: the judge build is debuggable so App Check accepts its debug token; rules-only memories are read again by a model once Munin leaves Sealed or Gemma 4 is installed; a Tier-2 job claimed before its memory is linked retries instead of being dropped; cloud requests are paced under the per-minute quota | [#39](https://github.com/vighriday/munin/pull/39) |
| 2026-11-29 | Re-read fix: memories whose summary Munin's rules wrote are read again by a model once one is allowed, not only those with no summary | [#40](https://github.com/vighriday/munin/pull/40) |
| 2026-11-29 | Polish from the real phone: bottom-bar labels stay on one line, and a rewatched creator is named with one @ | [#41](https://github.com/vighriday/munin/pull/41) |
| 2026-11-29 | Docs: the README's landing screenshot shows the page as it reads now, a private memory platform for short-form video | [#42](https://github.com/vighriday/munin/pull/42) |
| 2026-11-29 | Fix: the web app no longer waits forever on a Chrome whose built-in model check never answers; first run in Balanced or Boost always completes | [#43](https://github.com/vighriday/munin/pull/43) |
| 2026-11-29 | Docs: the 2:55 demo video is linked from the README (badge, link row and a clickable still) and from the landing page's hero | [#44](https://github.com/vighriday/munin/pull/44) |
