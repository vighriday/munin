import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `munin.android.compose` — layers Compose onto an already-configured Android
 * module (application or library). Apply AFTER the android plugin.
 */
class AndroidComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

        @Suppress("UNCHECKED_CAST")
        val extension = extensions.findByName("android") as? CommonExtension<*, *, *, *, *, *>
            ?: error("munin.android.compose requires an Android plugin applied first")
        configureAndroidCompose(extension)
    }
}
