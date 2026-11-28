import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.feature)
}

// libs.<library> accessors are not bound in build-script bodies here (Gradle 8.9 quirk); use the
// catalog API via lib(), matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.feature.settings"

    testOptions {
        // Compose UI tests resolve real string resources, which the assertions read back.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Settings reads/writes the persisted user choices; no other subsystem is needed — the
    // enforcement of those choices lives in :recorder-adapters, not here.
    implementation(project(":core-datastore"))
    // Backup/restore of the memory corpus is a Vault domain operation.
    implementation(project(":vault"))
    // The offline model-install surface (user-picked file) lives in :core-ml.
    implementation(project(":core-ml"))
    // Whether the cloud is usable right now: the build, the privacy mode and Remote Config decide it.
    implementation(project(":core-ai"))

    // Compose UI tests on the JVM via Robolectric. The convention plugin wires the
    // Compose test artifacts for INSTRUMENTED tests only, which need a device — so an accessibility
    // regression could never be caught in CI. Robolectric runs the same tests on the JVM.
    testImplementation(platform(lib("compose-bom")))
    testImplementation(lib("compose-ui-test-junit4"))
    debugImplementation(lib("compose-ui-test-manifest"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-ext-junit"))
    // The sample reels ViewModel test runs on a test dispatcher.
    testImplementation(project(":core-testing"))
}
