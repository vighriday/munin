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
    // api: VaultHealth reports a lost key with its crypto-level reason.
    api(project(":core-crypto"))
    implementation(project(":core-ml"))
    // The AI ledger's vocabulary and interface, shared with the module that makes the AI calls.
    implementation(project(":core-routing"))
    implementation(project(":observability"))

    // core-testing api-exports junit + coroutines-test + truth + turbine transitively.
    testImplementation(project(":core-testing"))
}
