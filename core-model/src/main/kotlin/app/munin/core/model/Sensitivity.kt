package app.munin.core.model

/**
 * Sensitivity is modelled as TWO orthogonal fields:
 *  - [SensitivityCategory] — *what the data is* (carried by provenance).
 *  - [SensitivityLevel] — the *gating decision*, deterministically derived.
 *
 * The category→level mapping lives HERE, once, and is referenced by the Vault
 * (fail-closed retention), the export/egress chokepoint, and the threat model.
 */
enum class SensitivityCategory {
    NONE,
    PERSONAL,
    HEALTH,
    FINANCIAL,
    SEXUAL,
    MINOR,
    ;

    /** Deterministic mapping to the gating level. Single source of truth. */
    val level: SensitivityLevel
        get() =
            when (this) {
                NONE -> SensitivityLevel.PUBLIC
                PERSONAL -> SensitivityLevel.PERSONAL
                HEALTH, FINANCIAL, SEXUAL -> SensitivityLevel.SENSITIVE
                MINOR -> SensitivityLevel.EXCLUDED
            }
}

/**
 * Gating level derived from [SensitivityCategory]. Gates frame retention, cloud
 * opt-in, and share guardrails.
 *
 * - [PUBLIC] — no restriction.
 * - [PERSONAL] — on-device only (the default posture for everything).
 * - [SENSITIVE] — extra guardrails: excluded from shares, never cloud-eligible.
 * - [EXCLUDED] — must not be persisted at all (fail-closed; e.g. detected minors).
 */
enum class SensitivityLevel { PUBLIC, PERSONAL, SENSITIVE, EXCLUDED }
