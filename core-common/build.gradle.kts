import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// See note in app/build.gradle.kts: resolve catalog libraries via the catalog API
// because type-safe `libs.<library>` accessors are not bound in build-script bodies.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.common"
}

dependencies {
    api(project(":core-model"))
    api(lib("kotlinx-coroutines-android"))
}
