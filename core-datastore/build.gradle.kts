import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.datastore"
}

dependencies {
    api(project(":core-model"))
    // The privacy mode is the routing policy's own type.
    api(project(":core-routing"))
    implementation(project(":core-common"))
    implementation(lib("datastore-preferences"))
}
