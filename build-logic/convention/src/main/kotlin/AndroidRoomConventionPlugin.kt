import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withGroovyBuilder

/**
 * `munin.android.room` — Room + KSP with schema export. Schemas are committed
 * (`<module>/schemas`) so migrations are reviewable.
 *
 * The KSP extension is configured by name rather than through its `KspExtension` type: the KSP 2
 * Gradle plugin is compiled with a newer Kotlin than the one Gradle embeds for compiling these
 * convention plugins, so referencing its classes here would not compile. Applying the plugin by id
 * and passing the processor arguments dynamically needs no compile-time view of KSP at all.
 */
class AndroidRoomConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.google.devtools.ksp")

        extensions.getByName("ksp").withGroovyBuilder {
            "arg"("room.schemaLocation", "$projectDir/schemas")
            "arg"("room.generateKotlin", "true")
        }
        dependencies {
            add("implementation", libs.findLibrary("room-runtime").get())
            add("implementation", libs.findLibrary("room-ktx").get())
            add("ksp", libs.findLibrary("room-compiler").get())
        }
    }
}
