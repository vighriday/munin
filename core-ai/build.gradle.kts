import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// :core-ai owns Munin's connection to Firebase: the app it initializes by hand, App Check, the Remote
// Config values that tune the AI, and the engines behind Firebase AI Logic's on-device slot. libs.<library> accessors are not bound in build-script bodies
// here; use the catalog API via lib(), matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.ai"

    // The prompts and schemas shared with the web app, read from their one home in the repository.
    sourceSets.getByName("main").assets.srcDir(rootProject.file("shared/prompts"))

    testOptions {
        // Firebase finds its components through manifest meta-data, which Robolectric merges only when
        // the Android resources are included.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    api(project(":core-routing"))
    implementation(project(":core-common"))
    implementation(project(":core-datastore"))
    implementation(project(":core-ml"))

    implementation(platform(lib("firebase-bom")))
    implementation(lib("firebase-appcheck"))
    implementation(lib("firebase-appcheck-debug"))
    implementation(lib("firebase-appcheck-playintegrity"))
    implementation(lib("firebase-config"))
    implementation(lib("firebase-ai"))
    // Google's Gemini Nano engine. Munin's own registrar replaces the one it ships, so that this engine
    // and Munin's Gemma engines serve the same on-device slot.
    implementation(lib("firebase-ai-ondevice"))
    implementation(lib("firebase-ai-ondevice-interop"))
    implementation(lib("mlkit-genai-common"))
    implementation(lib("lifecycle-process"))
    implementation(lib("kotlinx-serialization-json"))
    // The Gemma download is background work that survives the app closing.
    implementation(lib("work-runtime-ktx"))
    implementation(lib("hilt-work"))
    ksp(lib("hilt-ext-compiler"))
    // Generates the schemas behind structured output, for the cloud, Gemini Nano and Gemma alike.
    ksp(platform(lib("firebase-bom")))
    ksp(lib("firebase-ai-ksp-processor"))
    implementation(lib("kotlinx-coroutines-play-services"))

    testImplementation(project(":core-testing"))
    // The settings tests build a real Preferences DataStore in a temporary folder.
    testImplementation(lib("datastore-preferences"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("work-testing"))
    testImplementation(lib("androidx-test-core"))
    testImplementation(lib("androidx-test-ext-junit"))
}
