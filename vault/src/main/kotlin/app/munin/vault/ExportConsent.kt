package app.munin.vault

/**
 * The single consent gate the [PersonalContextApi] consults before it returns ANY fact.
 *
 * Implemented in `:app` over the off-by-default `personal_context_export_enabled` setting. Modelled as
 * its own fun-interface — not a raw boolean parameter — so the gate is impossible to forget: the API
 * calls [isGranted] on every query, and with no binding present nothing compiles. This mirrors the
 * app-lock `AppLockPolicy` gate.
 */
fun interface ExportConsent {
    /** True only when the user has explicitly opted the on-device context surface in. */
    suspend fun isGranted(): Boolean
}
