plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

android {
    namespace = "app.munin.segmenter"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    // The Segmenter is a live process on the God View: it reports spans + state changes.
    implementation(project(":observability"))
    // Its output lands in the Vault (WatchSpan sync-write); it depends only on the domain iface.
    implementation(project(":vault"))

    testImplementation(project(":core-testing"))
}
