import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/** Type-safe access to the app's version catalog from convention-plugin code. */
val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

private fun Project.intVersion(alias: String): Int =
    libs.findVersion(alias).get().requiredVersion.toInt()

/**
 * Shared Android + Kotlin configuration applied to every Android module (library
 * and application). Centralises SDK levels and the JDK-17 target so no module
 * repeats it.
 */
fun Project.configureKotlinAndroid(commonExtension: CommonExtension<*, *, *, *, *, *>) {
    commonExtension.apply {
        compileSdk = intVersion("compileSdk")
        defaultConfig {
            minSdk = intVersion("minSdk")
        }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        testOptions {
            // Run unit tests on the DEBUG variant only.
            //
            // `./gradlew test` otherwise runs every suite twice, and the release pass does not
            // merely duplicate the debug one — it fails. `compose-ui-test-manifest` supplies the
            // ComponentActivity that `createComposeRule()` launches into, and AndroidX ships it as
            // a `debugImplementation` dependency by design, so the release variant has no such
            // activity in its merged manifest and every Compose UI test dies with "Unable to
            // resolve activity for Intent ... ComponentActivity".
            //
            // There is nothing for the release pass to catch here regardless: no module has a
            // release-only source set, and unit tests do not run through R8. Disabling it makes
            // `test` mean "run the unit tests once" instead of "run them twice and fail".
            unitTests.all { test -> test.enabled = !test.name.contains("Release") }
        }
    }
    extensions.configure<KotlinAndroidProjectExtension> {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
        }
    }
}

/** JDK-17 configuration for pure-Kotlin/JVM modules (e.g. `:core-model`). */
fun Project.configureKotlinJvm() {
    extensions.configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    extensions.configure<KotlinJvmProjectExtension> {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
        }
    }
}
