import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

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
        add("implementation", libs.findLibrary("compose-ui").get())
        add("implementation", libs.findLibrary("compose-ui-graphics").get())
        add("implementation", libs.findLibrary("compose-ui-tooling-preview").get())
        add("implementation", libs.findLibrary("compose-material3").get())
        add("debugImplementation", libs.findLibrary("compose-ui-tooling").get())
        add("androidTestImplementation", libs.findLibrary("compose-ui-test-junit4").get())
        add("debugImplementation", libs.findLibrary("compose-ui-test-manifest").get())
    }
}
