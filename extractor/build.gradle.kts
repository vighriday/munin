import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// See app/build.gradle.kts: resolve catalog libraries via the catalog API.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.extractor"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-crypto"))
    implementation(project(":core-ml"))
    implementation(project(":vault"))
    // The maintenance worker reads the user's retention window.
    implementation(project(":core-datastore"))
    implementation(project(":recorder"))
    implementation(project(":observability"))

    implementation(lib("work-runtime-ktx"))
    implementation(lib("hilt-work"))
    ksp(lib("hilt-ext-compiler"))

    testImplementation(project(":core-testing"))
}
