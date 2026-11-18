import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jlleitschuh.gradle.ktlint.KtlintExtension

/**
 * Applies and configures ktlint (formatting) + detekt (static analysis) on every
 * module. Both block the build on failure — they are CI gates.
 */
fun Project.configureQuality() {
    pluginManager.apply("org.jlleitschuh.gradle.ktlint")
    pluginManager.apply("io.gitlab.arturbosch.detekt")

    extensions.configure<KtlintExtension> {
        android.set(true)
        ignoreFailures.set(false)
        filter {
            exclude { entry -> entry.file.path.contains("build/") }
        }
    }

    extensions.configure<DetektExtension> {
        buildUponDefaultConfig = true
        ignoreFailures = false
        parallel = true
        val projectConfig = rootProject.file("config/detekt/detekt.yml")
        if (projectConfig.exists()) {
            config.setFrom(projectConfig)
        }
    }
}
