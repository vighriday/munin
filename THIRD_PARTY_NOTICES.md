# Third-party notices

Munin is licensed under the [Apache License 2.0](LICENSE). It is built on the open-source and Google components below, each under its own license. Versions are pinned in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) for Android and in [`web/package-lock.json`](web/package-lock.json) for the web.

Only components that ship inside the Android app, the web app or the Chrome extension are listed. Build tools and test libraries (Gradle plugins, ktlint, detekt, JUnit, Truth, MockK, Robolectric, Turbine, Vite, Vitest, Playwright, ESLint, Prettier) are used only to build and test Munin and are not distributed with it.

## Android app

| Component | License |
| --- | --- |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Apache License 2.0 |
| AndroidX: Activity, Biometric, Compose (UI, Material 3, Material icons), Core, DataStore, Hilt integrations, Lifecycle, Navigation, Room, SQLite, WorkManager | Apache License 2.0 |
| Dagger and Hilt | Apache License 2.0 |
| Firebase Android SDKs: AI Logic (`firebase-ai`, `firebase-ai-ondevice`, `firebase-ai-ondevice-interop`), App Check, Remote Config | Apache License 2.0 |
| Google Play Integrity, used by App Check's Play Integrity provider in release builds | Android Software Development Kit License |
| ML Kit GenAI common, used by Firebase AI Logic to reach Gemini Nano through AICore | ML Kit Terms of Service |
| MediaPipe Tasks (text, vision, GenAI) | Apache License 2.0 |
| LiteRT-LM | Apache License 2.0 |
| SQLCipher for Android | BSD-style license from Zetetic LLC |

## Web app and Chrome extension

| Component | License |
| --- | --- |
| Firebase JavaScript SDK | Apache License 2.0 |
| LiteRT-LM for the web (`@litert-lm/core`), loaded only by the hosted site's Gemma bridge | Apache License 2.0 |
| Preact | MIT License |
| Newsreader, Plus Jakarta Sans, JetBrains Mono, Noto Serif Devanagari (through Fontsource) | SIL Open Font License 1.1 |

The web fonts' license texts ship next to the font files in the built site.

## Models

Munin does not include any model weights. Gemini Nano is provided by the phone's system (AICore) or by Chrome. Gemma 4 and EmbeddingGemma are downloaded by the user, from Hugging Face at pinned revisions, under the terms their publisher attaches to them. Cloud answers come from Gemini through Firebase AI Logic, under the Gemini API terms of the Firebase project that serves them.
