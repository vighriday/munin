import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// libs.<library> accessors are not bound in build-script bodies here; use the catalog API via lib(),
// matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.recorder"

    // The notification tests read this module's strings under Robolectric.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-crypto"))
    implementation(project(":core-datastore"))
    // The Recorder's accessibility service feeds captured reels through the Segmenter into the
    // Vault, and reports liveness/identity to the God View.
    implementation(project(":segmenter"))
    implementation(project(":vault"))
    implementation(project(":observability"))

    testImplementation(project(":core-testing"))
    testImplementation(lib("mockk"))
    // The capture service and its notification run under Robolectric, without a device.
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-core"))
    testImplementation(lib("androidx-test-ext-junit"))
}
