package app.munin.recorder

import app.munin.core.model.SourceApp

/**
 * Whether the user currently permits capture from a given [SourceApp] (real data
 * control, not a UI-only toggle). Consulted at the single capture choke point
 * ([AdapterRegistry.adapterFor]): a disabled app resolves to NO adapter, so nothing is read from it at
 * all — the setting is enforced in the capture path itself, where it cannot be bypassed.
 *
 * Must be cheap + non-blocking: it is called on the accessibility event path. The `:app` implementation
 * caches the persisted set in memory and updates it as the setting changes.
 *
 * Default posture is permissive-for-supported-apps: capture as a whole is already off until the user
 * grants accessibility AND presses Start, so this switch scopes an already-consented capture rather than
 * being the consent itself.
 */
fun interface CaptureAppPolicy {
    fun isEnabled(app: SourceApp): Boolean
}
