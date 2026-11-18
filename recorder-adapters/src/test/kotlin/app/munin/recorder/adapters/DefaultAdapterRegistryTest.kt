package app.munin.recorder.adapters

import app.munin.core.model.SourceApp
import app.munin.recorder.AdapterManifest
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureAppPolicy
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.ReelObservation
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Proves the per-app capture switch is enforced where it actually matters: a disabled
 * app resolves to NO adapter, so nothing can read it — the setting is not merely a UI state.
 */
class DefaultAdapterRegistryTest {
    private fun adapter(vararg supported: SourceApp): CaptureAdapter =
        object : CaptureAdapter {
            override val manifest =
                AdapterManifest(id = "fake-${supported.size}", version = 1, supportedApps = supported.toSet())

            override fun supports(sourceApp: SourceApp) = sourceApp in supported

            override fun observe(snapshot: CaptureSnapshot): ReelObservation? = null
        }

    private val allowAll = CaptureAppPolicy { true }

    @Test
    fun `resolves the most specific adapter when the app is enabled`() {
        val specific = adapter(SourceApp.INSTAGRAM_REELS)
        val generic = adapter(SourceApp.INSTAGRAM_REELS, SourceApp.YOUTUBE_SHORTS, SourceApp.GENERIC)
        val registry = DefaultAdapterRegistry(setOf(generic, specific), allowAll)

        assertThat(registry.adapterFor(SourceApp.INSTAGRAM_REELS)).isSameInstanceAs(specific)
    }

    @Test
    fun `a disabled app resolves to no adapter — it is never read`() {
        val instagram = adapter(SourceApp.INSTAGRAM_REELS)
        val policy = CaptureAppPolicy { it != SourceApp.INSTAGRAM_REELS }
        val registry = DefaultAdapterRegistry(setOf(instagram), policy)

        assertThat(registry.adapterFor(SourceApp.INSTAGRAM_REELS)).isNull()
    }

    @Test
    fun `disabling one app leaves the others capturing`() {
        val instagram = adapter(SourceApp.INSTAGRAM_REELS)
        val youtube = adapter(SourceApp.YOUTUBE_SHORTS)
        val policy = CaptureAppPolicy { it != SourceApp.INSTAGRAM_REELS }
        val registry = DefaultAdapterRegistry(setOf(instagram, youtube), policy)

        assertThat(registry.adapterFor(SourceApp.INSTAGRAM_REELS)).isNull()
        assertThat(registry.adapterFor(SourceApp.YOUTUBE_SHORTS)).isSameInstanceAs(youtube)
    }

    @Test
    fun `an enabled app with no adapter is still null`() {
        val registry = DefaultAdapterRegistry(setOf(adapter(SourceApp.INSTAGRAM_REELS)), allowAll)
        assertThat(registry.adapterFor(SourceApp.TIKTOK)).isNull()
    }
}
