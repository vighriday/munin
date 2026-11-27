# Contributing to Munin

Thanks for helping. Munin reads people's screens, so a handful of rules here are not up for negotiation; they are listed under [Project invariants](#project-invariants). Everything else is ordinary Android practice.

## Build environment

- **JDK 17 or newer** to run Gradle. All modules compile to Java 17 bytecode. The settings script applies the foojay toolchain resolver, which would download a JDK if a module ever asked for a specific toolchain. None does today, so the JDK that runs Gradle also does the compiling.
- **Android SDK** with `platforms;android-35` and `build-tools;35.0.0`. The Android Gradle Plugin (8.13.2) may also download its own default build-tools on the first build if they are missing.
- **`local.properties`** in the repository root (it is gitignored):

  ```properties
  sdk.dir=<path to your Android SDK>
  ```

- **A Firebase project (optional).** Without one, the app builds and runs entirely on the phone, and Settings says the cloud isn't configured in this build. To connect one, add its values to `local.properties`, or set `MUNIN_FIREBASE_API_KEY`, `MUNIN_FIREBASE_APP_ID`, `MUNIN_FIREBASE_PROJECT_ID` and `MUNIN_APPCHECK_DEBUG_TOKEN` in the environment. None of them belongs in the repository.

  ```properties
  munin.firebase.apiKey=<the API key of the project's Android app>
  munin.firebase.appId=<the Android app ID, 1:...:android:...>
  munin.firebase.projectId=<the project ID>
  # A debug token registered in App Check, used by debug and judge builds.
  munin.appcheck.debugToken=<token>
  ```

- **Gradle 8.14.7** comes from the wrapper. Use `./gradlew`, or `.\gradlew.bat` on Windows.

Every dependency and plugin version lives in `gradle/libs.versions.toml`. Add new ones there rather than hardcoding a version in a module script.

## The verification command

Before you open a pull request, run:

```sh
./gradlew check compileDebugAndroidTestKotlin assembleDebug assembleRelease
```

Use this exact command instead of a hand-picked list of tasks:

- `check` is where Gradle plugins register their gates, so it runs ktlint, detekt, the unit tests, Android lint and `t3Guard`, and it will pick up any gate added later.
- `compileDebugAndroidTestKotlin` compiles the instrumented tests. Neither `check` nor `assemble` compiles that source set, so without it a broken instrumented test goes unnoticed.
- `assembleRelease` falls back to debug signing when no keystore is configured. That is expected.

A few practical notes:

- `./gradlew ktlintFormat` fixes most formatting failures automatically.
- Unit tests run once, on the debug variant.
- Besides `debug` and `release`, the app has a `judge` build type, `./gradlew :app:assembleJudge`. It is release code signed with the debug key and attested by the App Check debug provider with the token from `munin.appcheck.debugToken`, so it installs and passes App Check on any phone. Release builds attest with Play Integrity instead.
- Screen tests are Compose UI tests that run on the JVM under Robolectric, so they live in `src/test` and run as part of `check`.
- The instrumented tests (`./gradlew connectedDebugAndroidTest`) need a connected device. They cover Keystore behaviour, wrong-key rejection, cascade deletes, storage integrity and database migrations, and they have not yet been run on hardware.

## Build scripts: keep the `lib()` helper

Module build scripts read the version catalog like this:

```kotlin
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

dependencies {
    implementation(lib("work-runtime-ktx"))
}
```

Type-safe `libs.<library>` accessors don't bind inside build-script bodies with this Gradle setup: the generated code compiles, but the accessor isn't available where the script body needs it. Please don't tidy this into `libs.…` calls. Plugin aliases in a `plugins {}` block, such as `alias(libs.plugins.munin.android.library)`, do work and are used throughout.

Shared configuration belongs in the convention plugins in `build-logic` (`munin.android.application`, `munin.android.library`, `munin.kotlin.library`, `munin.android.compose`, `munin.android.hilt`, `munin.android.room` and `munin.android.feature`), not copied between module scripts.

## Kotlin: import Munin types instead of spelling out `app.munin.…`

The package root is `app.munin`. In any scope that has a value named `app` (a property, a parameter or a local), an inline fully qualified name such as `app.munin.core.model.FrameRef(…)` resolves `app` to that value, and the build fails with "Unresolved reference 'munin'". Import the type and use its simple name.

## Project invariants

These hold across the whole codebase. A change that weakens one needs its own discussion and its own pull request, never a line inside an unrelated change.

1. **Capture scope fails closed.** Only a positively identified Reels or Shorts player may be read. In `SurfaceClassifier`, deny rules run before the positive check and win, and unknown structure is denied. Supporting another app means adding its package to the accessibility config and `SourceAppResolver`, plus an adapter that enforces the same gate, with tests built from that app's real but anonymized screen structure, including its DM, story, comment and feed screens. Never loosen a deny rule without a test proving the private screen it guarded is still denied.
2. **The accessibility service never acts.** No taps, typing, scrolling, gestures, node actions or global actions, anywhere in the code. `t3Guard` fails the build on the common call shapes, and the service configuration must never gain `canPerformGestures`. Reading what a node advertises (`actionList`) is fine; performing it is not. If the ban ever has to be lifted, change `t3Guard` itself in a pull request of its own so the decision is visible.
3. **No raw media leaves the device, or is even kept.** The app holds `INTERNET` for Firebase only, used as the user's privacy mode allows: nothing at all in Sealed mode, and never the user's own data, sensitive text or images. Keep the telemetry-transport removals and the `FirebaseInitProvider` removal in the app manifest, and check the *merged* manifest whenever you add a dependency, because libraries can add permissions and components back. Screen-reading frames are used in memory only: store derived data, never the frame, and never log it.
4. **Sensitivity gates apply to every surface that shows memory text.** Excluded content is never stored as a memory. Any screen, query or API that shows or hands out memory text filters out sensitive categories, as Home, the creator and topic pages, the quiz pool, the revisit queue, Replay and the context API already do. The deliberate exceptions today are Recall results for a typed query (including the detail card the user selects from those results) and the Consumed history. A new exception needs a code comment explaining why, and a test.
5. **Every model has a deterministic fallback.** A missing, slow or failing model degrades to plain code; it never crashes or blocks. Catch `Throwable` around model calls (an `OutOfMemoryError` is not an `Exception`), always rethrow `CancellationException`, bound inference time, and record which rung actually produced a result so a fallback is never labelled as model output.

A few conventions sit alongside the invariants:

- **Don't claim more than the evidence supports.** Respect the confidence bands: suppressed values are never stored, and low-confidence values stay behind a disclosure.
- **A missing value never means "delete".** An absent setting falls back to the safe default, the way retention falls back to "keep everything".
- **Show failures as failures.** A screen that can't load says so, instead of spinning forever or showing an empty state that reads as "you have no data".
- **User-facing text lives in string resources.** Add the Spanish string as well, or mark the string `translatable="false"` if it contains nothing to translate.
- **Database migrations are additive.** Bump the Room version, commit the exported schema JSON, and add a migration test.

## Testing on a device

- **Use a real phone.** Capture has only ever been exercised against the real Instagram and YouTube apps on physical hardware, and the emulator can't stand in for that. It is still fine for UI work.
- **Build a smaller APK** with the ABI filter, `./gradlew :app:assembleDebug -Pmunin.abi=arm64-v8a`, then install it with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. An unknown ABI value fails the build on purpose.
- **A locked phone keeps the vault shut.** The database key is wrapped by a Keystore key that only works while the device is unlocked. A process that starts while the phone is locked, for example for a WorkManager job, finds the vault closed: workers retry, capture drops the span it was saving, and nothing is reset. Keep that case apart from key loss. Only key material that can't be read leads to the key-recovery screen, and only the user's confirmation there resets the vault.
- **Restricted settings.** On Android 13 and later, a sideloaded app's accessibility switch can show up greyed out as a restricted setting. Open the app's App info, allow restricted settings from its menu, then enable the service. Onboarding walks through the same steps.
- **Installing a model** for testing: use Settings, under On-device AI, or `adb push` the file into `Android/data/app.munin/files/model-staging/` and relaunch the app.
- **On Windows**, run `adb` from PowerShell or Command Prompt. Git Bash rewrites arguments that look like paths, such as `/sdcard/…`, before `adb` sees them.
- **Debug-only tools.** Debug builds can dump the current window's structure with all text redacted (view ids, classes and positions only); use that to check the gate's markers against a new version of Instagram or YouTube. They also include a self-check that verifies Keystore backing, wrong-key rejection and cascade deletes on throwaway databases. Neither tool exists in release builds.

## Commits and pull requests

- Write commit messages in the [Conventional Commits](https://www.conventionalcommits.org/) style, with the module or area as the scope: `feat(capture): …`, `fix(vault): …`, `docs: …`, `test: …`, `build: …`, `ci: …`, `chore: …`.
- Keep pull requests small and focused on one logical change, with tests for the behaviour you add or fix.
- Say in the description how you verified the change, and whether any of it was checked on a real phone.
- Add a row for the change to the hackathon log at the end of [docs/BASELINE.md](docs/BASELINE.md), so the record of what was built after the baseline stays complete.
- Never commit secrets or large binaries. `keystore.properties`, keystores, `local.properties` and model files are gitignored for a reason.

## License

By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).
