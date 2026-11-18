# Munin

Munin is an Android app that remembers the Reels and Shorts you actually watch. While you scroll Instagram Reels or YouTube Shorts, it reads the text the player shows, notices which reels held your attention, and turns each one into a private memory you can search later: who posted it, what it said, and what it was about, whether that's a recipe, a product or a place. Everything is built and kept on the phone.

In Norse myth, Munin ("memory") is the raven that flies out over the world each day and returns to tell what it saw.

## How it works

```mermaid
flowchart LR
    screen["Reels or Shorts<br/>player on screen"] --> capture["Capture<br/>read-only accessibility service"]
    capture --> gate{"Clearly a Reels<br/>or Shorts player?"}
    gate -->|no| drop["Dropped<br/>nothing is stored"]
    gate -->|yes| segment["Segment<br/>one watch span per reel"]
    segment --> extract["Extract<br/>rules now, on-device model later"]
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

## Privacy, in short

- **Only the player.** Munin reads the Reels and Shorts players inside Instagram and YouTube. DMs and chats, stories, comment threads, feeds, search, profiles and every other app are never captured. When it isn't sure, it captures nothing.
- **Read-only.** The accessibility service never taps, types, scrolls or acts in any app. A build task, `t3Guard`, fails the build if gesture or node-action code shows up in the source.
- **Nothing can leave.** The app declares no INTERNET permission, so it has no way to send data. There is no account, no server and no analytics.
- **Encrypted at rest.** Memories live in a SQLCipher database whose key is wrapped by a key held in the Android Keystore.
- **You decide.** Start and stop capture, switch either app off, choose how long memories are kept, delete one memory or all of them, put the app behind biometrics or your screen lock, and export an encrypted backup.

[docs/PRIVACY.md](docs/PRIVACY.md) spells out exactly what is read, how keys are handled, and where the current limits are.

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
| Delete, erase, retention sweep, backup and restore | Unit-tested | Not yet run against a real encrypted database on a phone. |
| Deferred extraction and on-device models | Unit-tested | Installing and verifying a model file is tested; loading a real model on hardware is not proven. |
| Opt-in screen reading (MediaProjection) | Partial | Frames pass the same gates and are then discarded, but OCR is a placeholder that returns no text, and the vision model has no install path yet. |
| Tablet and foldable layouts | Unit-tested | Never run on a physical tablet or foldable. |

Known issues:

- Starting the app while the phone is locked can crash it, because the database key can only be used on an unlocked device. Unlock the phone first.
- Deleting a memory or erasing everything does not yet clear the memory graph or the list of capture sessions. See [docs/PRIVACY.md](docs/PRIVACY.md#known-limits).
- There is no update channel. If Instagram or YouTube changes its screen structure, capture stops (it fails closed) until a new build is installed.
- The Spanish translation is machine-drafted and has not had a native review.
- A wrong value on a card can be hidden, but not yet replaced with a correction.

## Building

**You need:**

- A JDK, version 17 or newer, to run Gradle. Every module compiles to Java 17 bytecode.
- The Android SDK with **platform 35** and **build-tools 35.0.0**. On the first build, the Android Gradle Plugin may also fetch its own default build-tools version if it is missing.
- A `local.properties` file in the repository root that points at the SDK (the file is gitignored):

  ```properties
  sdk.dir=<path to your Android SDK>
  ```

Gradle 8.9 comes from the wrapper, so there is nothing else to install.

**Verify everything** with the one command that every change should pass:

```sh
./gradlew check compileDebugAndroidTestKotlin assembleDebug assembleRelease
```

On Windows, run `.\gradlew.bat` with the same arguments. `check` runs ktlint, detekt, the unit tests, Android lint and `t3Guard`. `compileDebugAndroidTestKotlin` compiles the instrumented tests, which neither `check` nor `assemble` touches.

**Install on a phone.** By default the APK carries native libraries for four ABIs and comes close to 200 MB. The opt-in ABI filter builds a much smaller APK for your device:

```sh
./gradlew :app:assembleDebug -Pmunin.abi=arm64-v8a
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Accepted values are `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`, comma-separated for more than one. Anything else fails the build on purpose: a filter that matches no ABI would quietly produce an APK with no native libraries, and it would crash the first time it opened the database.

**Release signing.** Release builds use your key when one is configured, either in a `keystore.properties` file at the repository root (start from `keystore.properties.template`) or through environment variables:

| `keystore.properties` key | Environment variable |
| --- | --- |
| `storeFile` (relative to the repository root) | `MUNIN_STORE_FILE` |
| `storePassword` | `MUNIN_STORE_PASSWORD` |
| `keyAlias` | `MUNIN_KEY_ALIAS` |
| `keyPassword` | `MUNIN_KEY_PASSWORD` |

Each value is read from the file first and the environment second. If any value is missing, or the keystore file doesn't exist, `assembleRelease` still succeeds but signs with the debug key and prints a warning; that APK is fine for local testing and not for distribution. `scripts/generate-release-keystore.ps1` (PowerShell, needs `keytool`) creates a PKCS12 keystore together with a matching `keystore.properties`. For a PKCS12 keystore the key password must equal the store password. Keystores and `keystore.properties` are gitignored.

## Documentation

| Document | What it covers |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, data flow, on-device ML, storage and encryption, observability, build conventions |
| [docs/PRIVACY.md](docs/PRIVACY.md) | What is read and what never is, encryption, your controls, known limits |
| [docs/BASELINE.md](docs/BASELINE.md) | What existed before this repository, and what has been built since |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Build setup, project rules, device testing, commit style |

## License

Munin is licensed under the [Apache License 2.0](LICENSE).
