import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.feature)
}

// libs.<library> accessors are not bound in build-script bodies here (Gradle 8.9 quirk); use the
// catalog API via lib(), matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.feature.reflection"

    testOptions {
        // The accessibility tests resolve real string resources.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Features depend on subsystem DOMAIN surfaces only.
    implementation(project(":vault"))
    // The Recall Challenge words questions through hybrid inference (with a deterministic fallback).
    implementation(project(":core-ai"))

    // Compose UI tests on the JVM via Robolectric — same harness as :feature-settings and :app.
    testImplementation(platform(lib("compose-bom")))
    testImplementation(lib("compose-ui-test-junit4"))
    debugImplementation(lib("compose-ui-test-manifest"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-ext-junit"))
}
