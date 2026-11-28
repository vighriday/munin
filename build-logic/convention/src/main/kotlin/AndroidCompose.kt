import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType

/**
 * Enables Jetpack Compose and wires the Compose BOM + core artifacts. The Kotlin
 * 2.0 Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) is applied
 * by the caller, so no manual compiler-extension version is needed.
 */
fun Project.configureAndroidCompose(commonExtension: CommonExtension<*, *, *, *, *, *>) {
    commonExtension.buildFeatures {
        compose = true
    }
    dependencies {
        val bom = platform(libs.findLibrary("compose-bom").get())
        add("implementation", bom)
        add("androidTestImplementation", bom)
        add("testImplementation", bom)
        add("implementation", libs.findLibrary("compose-ui").get())
        add("implementation", libs.findLibrary("compose-ui-graphics").get())
        add("implementation", libs.findLibrary("compose-ui-tooling-preview").get())
        add("implementation", libs.findLibrary("compose-material3").get())
        add("debugImplementation", libs.findLibrary("compose-ui-tooling").get())
        add("androidTestImplementation", libs.findLibrary("compose-ui-test-junit4").get())
        add("debugImplementation", libs.findLibrary("compose-ui-test-manifest").get())
        add("testImplementation", libs.findLibrary("roborazzi").get())
        add("testImplementation", libs.findLibrary("roborazzi-compose").get())
    }
    configureScreenshots()
}

/**
 * Screenshot tests render screens to PNG on Robolectric so a person can look at them. Font
 * rasterizing differs between operating systems, so the images are not baselines and CI never runs
 * them. They run only on request, alone, writing to `build/outputs/roborazzi`:
 *
 *     ./gradlew :feature-home:testDebugUnitTest -Pmunin.screenshots
 */
private fun Project.configureScreenshots() {
    val screenshots = providers.gradleProperty("munin.screenshots").isPresent
    tasks.withType<Test>().configureEach {
        if (screenshots) {
            systemProperty("roborazzi.test.record", "true")
            filter {
                includeTestsMatching("*ScreenshotTest")
                isFailOnNoMatchingTests = false
            }
        } else {
            exclude("**/*ScreenshotTest*")
        }
    }
}
