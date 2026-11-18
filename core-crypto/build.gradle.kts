import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// See app/build.gradle.kts: type-safe `libs.<lib>` accessors are not injected into
// build-script bodies here (Gradle 8.9 quirk), so module deps use the catalog API.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.crypto"

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(lib("lifecycle-process"))

    // JVM unit tests for the capture-aware lock decision (Context is only touched in start(), which
    // the tests don't call; mockk supplies a stand-in so the pure decision logic is testable).
    testImplementation(lib("truth"))
    testImplementation(lib("junit"))
    testImplementation(lib("mockk"))

    // Instrumented tests — KeyVaultSecurityTest runs on a device against the real Keystore/TEE.
    androidTestImplementation(lib("androidx-test-ext-junit"))
    androidTestImplementation(lib("androidx-test-core"))
    androidTestImplementation(lib("androidx-test-runner"))
    androidTestImplementation(lib("truth"))
}
