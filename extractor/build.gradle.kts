import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
    alias(libs.plugins.munin.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// See app/build.gradle.kts: resolve catalog libraries via the catalog API.
val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.extractor"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))
    implementation(project(":core-crypto"))
    implementation(project(":core-ml"))
    // Tier-2, translation and catch-up ask their models through hybrid inference.
    implementation(project(":core-ai"))
    implementation(project(":vault"))
    // The maintenance worker reads the user's retention window.
    implementation(project(":core-datastore"))
    // The AI service reads sensitivity through an interface this module's classifier implements.
    implementation(project(":core-routing"))
    implementation(project(":recorder"))
    // The sample reels are scored by the same attention scorer a captured reel is.
    implementation(project(":segmenter"))
    implementation(project(":observability"))

    implementation(lib("work-runtime-ktx"))
    // The catch-up follows the app's foreground.
    implementation(lib("lifecycle-process"))
    implementation(lib("lifecycle-runtime-ktx"))
    // Reads the bundled sample memory, and shared/sensitivity-vectors.json in the vector test.
    implementation(lib("kotlinx-serialization-json"))
    implementation(lib("hilt-work"))
    ksp(lib("hilt-ext-compiler"))

    testImplementation(project(":core-testing"))
    testImplementation(lib("mockk"))
}

// The sensitivity cases live at the repository root so both platforms read the same file.
val sharedDir: String = rootProject.file("shared").absolutePath

tasks.withType<Test>().configureEach {
    systemProperty("munin.sharedDir", sharedDir)
}

/**
 * Copies the sample memory, and only it, out of `shared/` into a generated assets folder. The web app
 * reads the same file, so both platforms show the same sample reels.
 */
abstract class SampleMemoryAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val from = source.get().asFile
        val into = outputDir.get().asFile
        into.deleteRecursively()
        into.mkdirs()
        from.copyTo(into.resolve(from.name), overwrite = true)
    }
}

val sampleMemoryAsset =
    tasks.register<SampleMemoryAsset>("sampleMemoryAsset") {
        source.set(rootProject.layout.projectDirectory.file("shared/sample-memory.json"))
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(sampleMemoryAsset, SampleMemoryAsset::outputDir)
    }
}
