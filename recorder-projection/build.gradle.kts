import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

// libs.<library> accessors are not bound in build-script bodies here (Gradle 8.9 quirk); use the
// catalog API via lib() for module-specific external deps, matching the other modules.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.recorder.projection"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-ml"))
    implementation(project(":recorder"))
    implementation(project(":observability"))
    implementation(project(":core-datastore"))
    implementation(project(":core-database"))
    implementation(project(":vault"))

    testImplementation(project(":core-testing"))
    // Robolectric: the FramePipeline invariant tests exercise the OCR/vision path, which needs a real
    // android.graphics.Bitmap instance (not constructible on the bare JVM classpath).
    testImplementation(lib("robolectric"))
}
