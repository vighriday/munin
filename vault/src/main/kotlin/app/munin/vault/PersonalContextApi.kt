package app.munin.vault

/**
 * The consented, **derived-only** on-device context surface.
 *
 * Another on-device surface — a system assistant, an OEM launcher, a future AppFunctions provider —
 * can ask "what does this user care about?" and get back a small set of high-confidence, non-sensitive
 * [ContextFact]s. Three invariants make this safe, and tests enforce all three:
 *
 *  1. **Consent-gated** — every call first checks [ExportConsent]. Off by default; returns an empty
 *     list (never an error, never a partial leak) until the user explicitly opts in.
 *  2. **Derived-only** — a [ContextFact] carries an extracted field value and its kind, nothing else.
 *     No raw captured text, no OCR, no captions, no memory ids, no creator handles, no media.
 *  3. **Sensitivity-gated** — the fact pool is drawn from the HIGH-band, sensitivity-excluded query
 *     that already powers the quiz, so HEALTH / FINANCIAL / SEXUAL / MINOR content can never surface.
 *
 * This is an **in-process** API: it is a local query interface, not a transport. There is no
 * IPC, no serialization to another process, no network. The GA AppFunctions provider that will expose a
 * subset of this to the OS is a separate, later, GA-gated layer — no such code exists yet.
 */
interface PersonalContextApi {
    /**
     * The consented derived facts matching [query] (case-insensitive substring over the fact value /
     * kind; blank matches all), most-confident first, capped at [limit].
     *
     * Returns an empty list when consent is not granted — the caller cannot distinguish "no consent"
     * from "no facts", by design: absence of consent must not be an observable signal.
     */
    suspend fun facts(
        query: String = "",
        limit: Int = DEFAULT_LIMIT,
    ): List<ContextFact>

    companion object {
        /** Default cap on returned facts — a context hint, not a bulk export. */
        const val DEFAULT_LIMIT = 20
    }
}
