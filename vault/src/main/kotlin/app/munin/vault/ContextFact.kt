package app.munin.vault

/**
 * A single derived fact the [PersonalContextApi] may expose. This is the ENTIRE shape that can
 * cross the boundary — deliberately minimal so there is nothing raw to leak:
 *
 *  - [kind] — the Card kind the fact came from (e.g. "recipe", "product"). A category, not content.
 *  - [key] — the field name (e.g. "cuisine", "brand"). Structural, not user text.
 *  - [value] — the HIGH-band extracted value. This is the only free text. It is an *extracted,
 *    grounded* value (never LLM-authored), drawn from the sensitivity-excluded high-confidence pool AND
 *    from an allowlisted set of short, taxonomy-like interest fields only (see
 *    `PersonalContextApiImpl.SAFE_FIELDS`). Pointer/PII/free-prose fields — a product `url`, a place
 *    `address`/`geo`, a raw-caption `name`, a recipe `step` — are excluded by that allowlist even though
 *    they are HIGH-confidence, so a [value] is an interest tag, not a content pointer.
 *
 * There is intentionally NO source-memory id, creator handle, timestamp, or media pointer: an export
 * surface must not hand out receipts back into the raw vault.
 */
data class ContextFact(
    val kind: String,
    val key: String,
    val value: String,
)
