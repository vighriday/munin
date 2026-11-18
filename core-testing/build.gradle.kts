import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
}

val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.testing"
}

// A normal module whose MAIN source is test infrastructure, exported (`api`) so
// other modules' tests can reuse fixtures, fakes, and the dispatcher rule.
dependencies {
    api(project(":core-model"))
    api(project(":core-common"))
    api(lib("junit"))
    api(lib("kotlinx-coroutines-test"))
    api(lib("truth"))
    api(lib("turbine"))
}
