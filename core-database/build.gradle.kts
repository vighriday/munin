import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.room)
    alias(libs.plugins.munin.android.hilt)
}

val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.database"

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Expose the exported Room schemas to instrumented tests so MigrationTestHelper can
    // open each historical version and validate the real migrations on-device.
    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-crypto"))
    implementation(lib("sqlcipher-android"))
    implementation(lib("androidx-sqlite"))

    // JVM unit tests (entity value-semantics) — core-testing api-exports junit + truth + coroutines-test.
    testImplementation(project(":core-testing"))
    testImplementation(lib("mockk"))
    // Robolectric DAO tests against a framework in-memory database (no SQLCipher on the JVM).
    testImplementation(lib("robolectric"))
    testImplementation(lib("androidx-test-ext-junit"))
    testImplementation(lib("androidx-test-core"))

    // Instrumented migration tests — run on a device/emulator.
    androidTestImplementation(lib("room-testing"))
    androidTestImplementation(lib("androidx-test-ext-junit"))
    androidTestImplementation(lib("androidx-test-core"))
    androidTestImplementation(lib("androidx-test-runner"))
    androidTestImplementation(lib("truth"))
}
