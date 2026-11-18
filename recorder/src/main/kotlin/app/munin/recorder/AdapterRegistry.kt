package app.munin.recorder

import app.munin.core.model.SourceApp

/**
 * Resolves the [CaptureAdapter] for a given [SourceApp]. Implemented in
 * `:recorder-adapters` (which aggregates all registered adapters) and injected
 * into the Recorder's capture path via Hilt.
 */
interface AdapterRegistry {
    fun adapterFor(sourceApp: SourceApp): CaptureAdapter?
}
