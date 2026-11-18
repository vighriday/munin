import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.feature)
}

// libs.<library> accessors are not bound in build-script bodies here (Gradle 8.9 quirk); use the
// catalog API via lib(), matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.feature.observability"

    testOptions {
        // The God View / Consumed tests resolve real string resources and read them back, which is
        // the only way to prove the screens render from `res/` rather than from inline literals.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // The God View reads the observability domain surface (live snapshot, audit trail) plus
    // the Vault's read side (sessions + watch spans) for the "Consumed" panel.
    implementation(project(":observability"))
    implementation(project(":vault"))

    testImplementation(project(":core-testing"))

    // Compose UI tests on the JVM via Robolectric. The convention plugin wires the
    // Compose test artifacts for INSTRUMENTED tests only, which need a device.
    testImplementation(platform(lib("compose-bom")))
    testImplementation(lib("compose-ui-test-junit4"))
    debugImplementation(lib("compose-ui-test-manifest"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-ext-junit"))
}
