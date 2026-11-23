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
    // The AI service reads sensitivity through an interface this module's classifier implements.
    implementation(project(":core-routing"))
    implementation(project(":recorder"))
    implementation(project(":observability"))

    implementation(lib("work-runtime-ktx"))
    // Reads shared/sensitivity-vectors.json in the vector test.
    testImplementation(lib("kotlinx-serialization-json"))
    implementation(lib("hilt-work"))
    ksp(lib("hilt-ext-compiler"))

    testImplementation(project(":core-testing"))
}

// The sensitivity cases live at the repository root so both platforms read the same file.
val sharedDir: String = rootProject.file("shared").absolutePath

tasks.withType<Test>().configureEach {
    systemProperty("munin.sharedDir", sharedDir)
}
