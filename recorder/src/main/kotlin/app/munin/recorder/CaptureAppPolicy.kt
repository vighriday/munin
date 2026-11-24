package app.munin.recorder

import app.munin.core.model.SourceApp

/**
 * Whether the user currently permits capture from a given [SourceApp] (real data
 * control, not a UI-only toggle). Consulted first on every accessibility event, before any node tree is
 * walked, and again at [AdapterRegistry.adapterFor]: a disabled app is not read at all.
 *
 * Must be cheap + non-blocking: it is called on the accessibility event path. The `:app` implementation
 * caches the persisted set in memory and updates it as the setting changes, and reports every app as
 * off until that first read lands.
 *
 * Once loaded, supported apps are on unless switched off: capture as a whole is already off until the
 * user grants accessibility AND presses Start, so this switch scopes an already-consented capture rather
 * than being the consent itself.
 */
fun interface CaptureAppPolicy {
    fun isEnabled(app: SourceApp): Boolean
}
