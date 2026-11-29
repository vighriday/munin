import com.android.build.api.variant.HasUnitTestBuilder
import org.gradle.api.artifacts.VersionCatalogsExtension
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("munin.android.application")
    id("munin.android.compose")
    id("munin.android.hilt")
}

// NOTE: type-safe `libs.<library>` accessors are not injected into build-script
// bodies in this build environment (Gradle 8.9 quirk — the generated
// LibrariesForLibs compiles but isn't bound in the body). Convention plugins use
// the catalog API instead, so we do the same here for module-specific deps.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

// ─── Release signing ─────────────────────────────────────────────────────────
// The real key material NEVER lives in git. It is read, in order, from:
//   1. keystore.properties at the repo root   (gitignored — see .gitignore)
//   2. environment variables                  (for CI, which has no file)
// If neither supplies a usable, on-disk keystore, the release build falls back to
// the debug signing key so contributors and CI can still `assembleRelease` without
// the private key — that artifact is for local testing only, NOT for distribution.
// See keystore.properties.template.
val keystoreProperties =
    Properties().apply {
        val file = rootProject.file("keystore.properties")
        if (file.exists()) FileInputStream(file).use { load(it) }
    }

fun signingValue(
    propKey: String,
    envKey: String,
): String? = keystoreProperties.getProperty(propKey) ?: System.getenv(envKey)

val releaseStoreFilePath = signingValue("storeFile", "MUNIN_STORE_FILE")
val releaseStorePassword = signingValue("storePassword", "MUNIN_STORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "MUNIN_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "MUNIN_KEY_PASSWORD")

// Only treat release signing as available when every field is present AND the
// keystore file actually exists on disk (a stale path must not fail the build).
val releaseStoreFile = releaseStoreFilePath?.let { rootProject.file(it) }
val hasReleaseSigning =
    releaseStoreFile?.exists() == true &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

// Warn (once, at configuration time) only when a release/bundle build is actually
// requested without a keystore — so `assembleDebug`/`test` stay quiet. Kept at
// top-level script scope where `gradle`/`logger` (Project members) resolve cleanly.
if (!hasReleaseSigning) {
    val wantsReleaseArtifact =
        gradle.startParameter.taskNames.any {
            it.contains("release", ignoreCase = true) || it.contains("bundle", ignoreCase = true)
        }
    if (wantsReleaseArtifact) {
        logger.warn(
            "Munin: no release keystore found (keystore.properties / MUNIN_STORE_* env). " +
                "The release build will be DEBUG-SIGNED — fine for local testing, NOT for " +
                "distribution or any Play track. See keystore.properties.template.",
        )
    }
}

// ─── Firebase ────────────────────────────────────────────────────────────────
// The Firebase project and the App Check debug token come from local.properties (gitignored) or the
// environment, never from the repository. With none present the build still succeeds: the app runs
// fully on the device and reports the cloud as not configured in this build.
val localProperties =
    Properties().apply {
        val file = rootProject.file("local.properties")
        if (file.exists()) FileInputStream(file).use { load(it) }
    }

fun localOrEnv(
    propKey: String,
    envKey: String,
): String = localProperties.getProperty(propKey)?.takeIf { it.isNotBlank() } ?: System.getenv(envKey).orEmpty()

val firebaseApiKey = localOrEnv("munin.firebase.apiKey", "MUNIN_FIREBASE_API_KEY")
val firebaseAppId = localOrEnv("munin.firebase.appId", "MUNIN_FIREBASE_APP_ID")
val firebaseProjectId = localOrEnv("munin.firebase.projectId", "MUNIN_FIREBASE_PROJECT_ID")
val appCheckDebugToken = localOrEnv("munin.appcheck.debugToken", "MUNIN_APPCHECK_DEBUG_TOKEN")

/** A Java string literal for a BuildConfig field. */
fun literal(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "app.munin"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "app.munin"
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "FIREBASE_API_KEY", literal(firebaseApiKey))
        buildConfigField("String", "FIREBASE_APP_ID", literal(firebaseAppId))
        buildConfigField("String", "FIREBASE_PROJECT_ID", literal(firebaseProjectId))
        // Release builds attest with Play Integrity; debug and judge builds override this below.
        buildConfigField("String", "APP_CHECK_MODE", literal("PLAY_INTEGRITY"))

        // Opt-in ABI filter for device installs: `-Pmunin.abi=arm64-v8a`.
        //
        // Unfiltered, the APK carries FOUR ABIs. MediaPipe ships a JNI blob per architecture and
        // `libllm_inference_engine_jni.so` alone is 27-30MB in each of them, so the debug APK reaches
        // 234MB of which roughly three quarters can never execute on any given device. That is not
        // merely wasteful: a streamed install that large is slow and fragile enough over USB to knock
        // `adbd` offline mid-transfer, which is exactly how this was found.
        //
        // Deliberately OFF by default. The emulator is x86_64 and CI builds for everything, so
        // filtering unconditionally would break both to speed up one workflow. A device session opts
        // in and gets an APK about a third the size; every other caller is unaffected.
        val requestedAbis =
            providers.gradleProperty("munin.abi").orNull
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        if (requestedAbis.isNotEmpty()) {
            // Validated, because the failure mode of a typo is silent and expensive. `abiFilters`
            // is an intersection: a value matching no real ABI removes EVERY native library and
            // still produces an APK that installs cleanly, then dies on the first JNI call — which
            // for this app is SQLCipher opening the vault. `-Pmunin.abi=arm64` (missing the
            // `-v8a`) is the obvious slip and would do exactly that.
            val known = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            val unknown = requestedAbis.filterNot { it in known }
            require(unknown.isEmpty()) {
                "munin.abi contains unknown ABI(s) $unknown. Valid values: ${known.sorted()}. " +
                    "An unmatched filter silently strips every native library from the APK."
            }
            ndk { abiFilters += requestedAbis }
        }
    }

    testOptions {
        // The navigation tests resolve real string resources and real Material dimensions.
        unitTests.isIncludeAndroidResources = true
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // Cover every install path: v1 (JAR, older APIs), v2/v3 (whole-APK,
                // key rotation). v4 is left at the AGP default (adb-incremental only).
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "APP_CHECK_MODE", literal("DEBUG"))
            // Without a registered token the debug provider generates one and logs it for registration.
            if (appCheckDebugToken.isNotEmpty()) {
                resValue("string", "firebase_app_check_debug_token", appCheckDebugToken)
            }
        }
        release {
            // Minification stays OFF, deliberately, and the keep-rules are written and wired below
            // so that turning it on is a one-line change plus a device pass.
            //
            // R8 failures in this app would be reflective ones — Room's generated `*_Impl` lookups,
            // SQLCipher's and MediaPipe's JNI entry points, WorkManager instantiating workers by
            // name, the system constructing the AccessibilityService. None of those fail at build
            // time. They fail on a device, on one code path, as a ClassNotFoundException or an
            // UnsatisfiedLinkError — and the worst of them (SQLCipher) means the vault does not
            // open at all. Enabling this unverified would trade an honest large APK for a smaller
            // one that might not start.
            //
            // app/proguard-rules.pro lists the device checks required before flipping this.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Release-signed when a keystore is configured; otherwise debug-signed so
            // the build still assembles (warned about above). Never for distribution
            // unless release-signed.
            signingConfig =
                if (hasReleaseSigning) {
                    signingConfigs.getByName("release")
                } else {
                    signingConfigs.getByName("debug")
                }
        }
        // The APK judges install: release code, the debug signing key so it installs anywhere, and the
        // App Check debug provider with the registered token baked in, so Firebase services that
        // enforce App Check accept it on any phone without Play Integrity.
        create("judge") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("debug")
            // Firebase's debug App Check provider ignores a baked-in debug token in a non-debuggable
            // build ("debug token found in a non-debuggable Release build! Ignoring token") and falls
            // back to a random, unregistered one, so every cloud call would fail App Check. No app code
            // reads BuildConfig.DEBUG, and minify is off, so this changes nothing else about the build.
            isDebuggable = true
            versionNameSuffix = "-judge"
            buildConfigField("String", "APP_CHECK_MODE", literal("DEBUG"))
            if (appCheckDebugToken.isNotEmpty()) {
                resValue("string", "firebase_app_check_debug_token", appCheckDebugToken)
            }
        }
    }
}

// Unit tests run once, on the debug variant (build-logic switches off the release ones by name). The
// judge build type is new to that filter, so its unit tests are not generated at all.
androidComponents {
    beforeVariants(selector().withBuildType("judge")) { variant ->
        (variant as? HasUnitTestBuilder)?.enableUnitTest = false
    }
}

dependencies {
    // Composition root depends on everything so Hilt aggregates every @InstallIn module.
    implementation(project(":core-common"))
    implementation(project(":core-model"))
    implementation(project(":core-crypto"))
    implementation(project(":core-database"))
    implementation(project(":core-datastore"))
    implementation(project(":core-ui"))
    implementation(project(":core-ml"))
    implementation(project(":core-ai"))
    implementation(project(":vault"))
    implementation(project(":recorder"))
    implementation(project(":recorder-adapters"))
    implementation(project(":recorder-projection"))
    implementation(project(":extractor"))
    implementation(project(":segmenter"))
    implementation(project(":observability"))
    implementation(project(":feature-home"))
    implementation(project(":feature-knowledge"))
    implementation(project(":feature-observability"))
    implementation(project(":feature-recall"))
    implementation(project(":feature-reflection"))
    implementation(project(":feature-mirror"))
    implementation(project(":feature-settings"))

    implementation(lib("androidx-core-ktx"))
    implementation(lib("activity-compose"))
    implementation(lib("navigation-compose"))
    implementation(lib("lifecycle-runtime-compose"))
    implementation(lib("hilt-navigation-compose"))

    implementation(lib("work-runtime-ktx"))
    implementation(lib("hilt-work"))
    ksp(lib("hilt-ext-compiler"))

    // CryptoObject-bound biometric / device-credential app-lock.
    implementation(lib("biometric"))

    // Compose UI tests on the JVM via Robolectric — the same harness :feature-settings uses.
    // Navigation is layout, and a layout regression on a form factor nobody has on their desk is
    // invisible in an ordinary unit test, so the size-class behaviour is asserted here.
    testImplementation(platform(lib("compose-bom")))
    testImplementation(lib("compose-ui-test-junit4"))
    debugImplementation(lib("compose-ui-test-manifest"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-ext-junit"))
    testImplementation(lib("junit"))
    testImplementation(lib("truth"))
    testImplementation(lib("mockk"))
}
