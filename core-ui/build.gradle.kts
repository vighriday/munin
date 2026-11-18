plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.compose)
}

android {
    namespace = "app.munin.core.ui"
}

dependencies {
    implementation(project(":core-common"))
    implementation(project(":core-model"))
}
