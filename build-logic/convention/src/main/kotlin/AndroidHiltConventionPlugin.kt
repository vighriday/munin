import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/** `munin.android.hilt` — Hilt DI with KSP code-gen for any module that needs it. */
class AndroidHiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.google.devtools.ksp")
        pluginManager.apply("com.google.dagger.hilt.android")
        dependencies {
            add("implementation", libs.findLibrary("hilt-android").get())
            add("ksp", libs.findLibrary("hilt-compiler").get())
        }
        // Hilt 2.58 reads Kotlin metadata through kotlin-metadata-jvm 2.2.20, which stops at metadata 2.3.
        // Firebase AI Logic brings in classes compiled with Kotlin 2.4, so the compiler needs the library
        // from the project's own Kotlin version, which reads one version ahead.
        val kotlinVersion = libs.findVersion("kotlin").get().requiredVersion
        configurations.configureEach {
            resolutionStrategy.eachDependency {
                if (requested.group == "org.jetbrains.kotlin" && requested.name == "kotlin-metadata-jvm") {
                    useVersion(kotlinVersion)
                }
            }
        }
    }
}
