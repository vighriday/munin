import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/**
 * `munin.android.feature` — a presentation-only feature module. Bundles library
 * + Compose + Hilt and the standard feature deps (core-ui/common/model, nav).
 * Features depend on subsystem DOMAIN surfaces only — never other features.
 */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("munin.android.library")
        pluginManager.apply("munin.android.compose")
        pluginManager.apply("munin.android.hilt")

        dependencies {
            add("implementation", project(":core-ui"))
            add("implementation", project(":core-common"))
            add("implementation", project(":core-model"))
            add("implementation", libs.findLibrary("hilt-navigation-compose").get())
            add("implementation", libs.findLibrary("lifecycle-runtime-compose").get())
            add("implementation", libs.findLibrary("lifecycle-viewmodel-compose").get())
            add("implementation", libs.findLibrary("navigation-compose").get())
        }
    }
}
