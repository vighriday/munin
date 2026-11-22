import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.compose)
}

val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.ui"

    testOptions {
        // Compose UI tests resolve real string resources, which the assertions read back.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core-common"))
    implementation(project(":core-model"))
    // api: a provenance chip is described in the router's terms: engine, data origin, reasons.
    api(project(":core-routing"))

    // Compose UI tests on the JVM via Robolectric.
    testImplementation(platform(lib("compose-bom")))
    testImplementation(lib("compose-ui-test-junit4"))
    debugImplementation(lib("compose-ui-test-manifest"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-core"))
    testImplementation(lib("androidx-test-ext-junit"))
}
