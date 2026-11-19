import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// See app/build.gradle.kts: type-safe `libs.<lib>` accessors don't bind in build-script
// bodies under Gradle 8.9 here — resolve catalog libraries via the catalog API instead.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.observability"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-crypto"))
    // The audit_log table lives in :core-database (single owner of Room / the encrypted DB);
    // this module maps over its AuditDao. No Room compiler needed here.
    implementation(project(":core-database"))

    testImplementation(project(":core-testing"))
    testImplementation(lib("kotlinx-coroutines-test"))
    testImplementation(lib("turbine"))
}
