plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

android {
    namespace = "app.munin.recorder.adapters"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":recorder"))

    testImplementation(project(":core-testing"))
}
