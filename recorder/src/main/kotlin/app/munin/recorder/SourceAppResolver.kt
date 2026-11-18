package app.munin.recorder

import app.munin.core.model.SourceApp

/**
 * Maps an Android package name to a known short-form [SourceApp].
 *
 * **Allowlist scoped to only the apps with a gated adapter** (Instagram Reels, YouTube Shorts).
 * TikTok / Snapchat / Facebook were removed: their only handler was the gateless
 * [GenericHeuristicAdapter], which would scrape chat/comment/profile text with no reel-surface proof.
 * They return to the allowlist only when each ships a fail-closed, surface-gated adapter.
 *
 * NOTE: a package match no longer implies "capturable" — it only means "an adapter exists". The
 * per-snapshot [SurfaceClassifier] decides whether any given screen is actually a Reel/Short player.
 */
object SourceAppResolver {
    private val byPackage: Map<String, SourceApp> =
        mapOf(
            "com.instagram.android" to SourceApp.INSTAGRAM_REELS,
            "com.google.android.youtube" to SourceApp.YOUTUBE_SHORTS,
        )

    fun fromPackage(packageName: String): SourceApp = byPackage[packageName] ?: SourceApp.UNKNOWN

    fun isShortFormApp(packageName: String): Boolean = byPackage.containsKey(packageName)
}
