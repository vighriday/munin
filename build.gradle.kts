// Root build script. All plugins declared here (apply false) so the version is
// resolved once from the catalog; modules opt in via convention plugins.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

/**
 * The T3 quarantine, as a build gate rather than a convention.
 *
 * Munin is banned from acting inside another app: no synthesized
 * gestures, no accessibility actions performed on someone else's node tree. That ban is load-bearing
 * for every trust claim the product makes, because the whole privacy posture rests on one sentence —
 * *the accessibility service only reads; it never acts.*
 *
 * Until now the rule was enforced by a human remembering to grep during review. That is exactly the
 * kind of guarantee that holds until the one review where nobody does. This task greps instead, and
 * fails the build.
 *
 * If the decision is ever deliberately reversed, this task is the thing to change — which is the
 * point. Reversing it becomes a visible, reviewable edit to a file named after the ban, rather than a
 * capability that arrives quietly inside an unrelated commit.
 */
val t3Guard by tasks.registering {
    group = "verification"
    description = "Fails if any gesture/action dispatch enters the source tree (T3 quarantine)."

    val sources =
        fileTree(rootDir) {
            include("**/src/**/*.kt")
            exclude("**/build/**")
        }
    // Resolved through providers and captured as plain values, so the action closure holds no
    // reference to the Gradle script object graph and the configuration cache can serialize it.
    val sourceFiles = sources.elements
    val root = rootDir

    inputs.files(sources)
    outputs.upToDateWhen { true }

    doLast {
        // `performAction` is matched with its ACTION_ argument rather than bare: reading `actionList`
        // to report what a node ADVERTISES is allowed, and is exactly what the God View inventory
        // does. Invoking one is not.
        val banned =
            listOf(
                "dispatchGesture",
                "GestureDescription",
                "performAction(AccessibilityNodeInfo.ACTION_",
                "performAction(ACTION_",
                "performAction(AccessibilityNodeInfo.AccessibilityAction.",
            )
        val hits = mutableListOf<String>()
        sourceFiles.get().forEach { location ->
            val file = location.asFile
            file.readLines().forEachIndexed { index, line ->
                // Skip comment lines, so the documents that explain the ban do not trip it.
                val code = line.trim()
                if (code.startsWith("*") || code.startsWith("//") || code.startsWith("/*")) {
                    return@forEachIndexed
                }
                banned.firstOrNull { code.contains(it) }?.let { token ->
                    hits += "${file.relativeTo(root)}:${index + 1}  $token"
                }
            }
        }
        if (hits.isNotEmpty()) {
            throw GradleException(
                buildString {
                    appendLine("T3 quarantine violated - Munin must never act inside another app.")
                    appendLine("Its accessibility service only reads the screen; it never taps, types or acts.")
                    appendLine("Reversing the ban must be a deliberate, reviewed edit to the t3Guard task.")
                    appendLine()
                    hits.forEach { appendLine("  $it") }
                },
            )
        }
    }
}

// Wired into `check` so it runs with the rest of verification, and into every module's build so a
// plain `assembleDebug` cannot skip it. A gate nobody runs is decorative.
subprojects {
    tasks.matching { it.name == "check" }.configureEach { dependsOn(t3Guard) }
    tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(t3Guard) }
}
