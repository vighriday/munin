package app.munin.recorder.adapters

import app.munin.core.model.SourceApp
import app.munin.recorder.AdapterManifest
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.ReelObservation
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-agnostic fallback adapter — **INERT.** Its old gate (`@handle` + a 24-char
 * line) is a *chat* signature, not a reel one, so on a DM/comment/profile screen it would scrape
 * private text with zero player-surface proof. Until it has a fail-closed,
 * surface-gated implementation it captures **nothing**: `supportedApps` is empty and [supports]
 * returns false, so the registry never selects it, and [observe] always returns null.
 *
 * It is kept registered (rather than deleted) so the DI graph and any "list of adapters" telemetry
 * still shows a named, deliberately-disabled fallback instead of a silent gap.
 */
@Singleton
class GenericHeuristicAdapter
    @Inject
    constructor() : CaptureAdapter {
        override val manifest =
            AdapterManifest(
                id = "generic-heuristic",
                version = 2,
                supportedApps = emptySet(),
            )

        override fun supports(sourceApp: SourceApp): Boolean = false

        /** Fail-closed: no proven surface gate ⇒ never capture. */
        override fun observe(snapshot: CaptureSnapshot): ReelObservation? = null
    }
