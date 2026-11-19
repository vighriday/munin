@file:Suppress("UnstableApiUsage")

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Lets Gradle download a JDK for any module that declares a Java toolchain. No module declares
    // one today: every module compiles with the JDK running Gradle (17 or newer) and targets Java 17
    // bytecode through the convention plugins.
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Munin"

// ─── Module graph ──────────────────────────────────────────────────────────────
include(":app")
include(":core-common")
include(":core-model")
include(":core-routing")
include(":core-ai")
include(":core-crypto")
include(":core-database")
include(":core-datastore")
include(":core-ui")
include(":core-ml")
include(":core-testing")
include(":vault")
include(":recorder")
include(":recorder-adapters")
include(":recorder-projection")
include(":extractor")
include(":segmenter")
include(":observability")
include(":feature-home")
include(":feature-observability")
include(":feature-recall")
include(":feature-knowledge")
include(":feature-reflection")
include(":feature-mirror")
include(":feature-settings")
