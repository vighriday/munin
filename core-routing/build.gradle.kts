import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.kotlin.library)
}

// :core-routing is pure Kotlin/JVM, like :core-model: the privacy policy that decides where each AI
// request may run is unit-tested on the JVM, and its decisions are pinned by vectors that the web
// router must reproduce too.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

dependencies {
    api(project(":core-model"))

    // Reads shared/routing-vectors.json in the vector test.
    testImplementation(lib("kotlinx-serialization-json"))
}

// The routing vectors live at the repository root so both platforms read the same file.
val sharedDir: String = rootProject.file("shared").absolutePath

tasks.withType<Test>().configureEach {
    systemProperty("munin.sharedDir", sharedDir)
}
