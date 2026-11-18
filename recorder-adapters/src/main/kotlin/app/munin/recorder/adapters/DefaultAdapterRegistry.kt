package app.munin.recorder.adapters

import app.munin.core.model.SourceApp
import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureAppPolicy
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggregates all registered [CaptureAdapter]s (Hilt multibinding) and resolves the
 * **most specific** one that supports a given app — an app-specific adapter (small
 * supported-app set) wins over the generic fallback (all apps).
 *
 * Enforces the user's per-app capture choice FIRST: an app the user has switched off
 * resolves to no adapter, so it is never read. Checking here — the single choke point every capture
 * path goes through — means the setting cannot be bypassed by any caller.
 */
@Singleton
class DefaultAdapterRegistry
    @Inject
    constructor(
        private val adapters: Set<@JvmSuppressWildcards CaptureAdapter>,
        private val appPolicy: CaptureAppPolicy,
    ) : AdapterRegistry {
        override fun adapterFor(sourceApp: SourceApp): CaptureAdapter? {
            if (!appPolicy.isEnabled(sourceApp)) return null
            return adapters
                .filter { it.supports(sourceApp) }
                .minByOrNull { it.manifest.supportedApps.size }
        }
    }
