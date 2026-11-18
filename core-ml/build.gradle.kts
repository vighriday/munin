import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.munin.android.library)
}

val versionCatalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

fun lib(alias: String) = versionCatalog.findLibrary(alias).get()

android {
    namespace = "app.munin.core.ml"
}

dependencies {
    api(project(":core-model"))
    implementation(project(":core-common"))

    // On-device text embedding (EmbeddingGemma via LiteRT).
    implementation(lib("mediapipe-tasks-text"))
    // On-device generative LLM (Gemma on LiteRT-LM, background) for Tier-2 summaries:
    // the top rung of the fallback ladder.
    implementation(lib("mediapipe-tasks-genai"))
    // On-device OCR (ML Kit Text Recognition) is intentionally NOT on the classpath. It transitively
    // pulls android.permission.INTERNET + Google's Clearcut/CCT telemetry transport into the shipped
    // APK, which breaks Munin's zero-egress invariant. OCR
    // is a stub today (MlKitOcrEngine returns emptyList), so this costs no functionality. Re-add ONLY
    // with egress fully blocked — an offline OCR engine, or a hard INTERNET-strip in the app manifest
    // plus a deny-all network_security_config — when the pixel tier is actually built. Never restore
    // this line bare.
    // implementation(lib("mlkit-text-recognition"))
    // On-device 512-d vision embedding (MediaPipe Image Embedder) — pixel tier.
    implementation(lib("mediapipe-tasks-vision"))
}
