plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

android {
    namespace = "app.munin.recorder"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-datastore"))
    // The Recorder's accessibility service feeds captured reels through the Segmenter into the
    // Vault, and reports liveness/identity to the God View.
    implementation(project(":segmenter"))
    implementation(project(":vault"))
    implementation(project(":observability"))

    testImplementation(project(":core-testing"))
}
