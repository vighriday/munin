plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
}

android {
    namespace = "app.munin.vault"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-database"))
    implementation(project(":core-crypto"))
    implementation(project(":core-ml"))
    implementation(project(":observability"))

    // core-testing api-exports junit + coroutines-test + truth + turbine transitively.
    testImplementation(project(":core-testing"))
}
