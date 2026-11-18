package app.munin.vault

import app.munin.core.model.MemoryId

/**
 * A single high-confidence, sensitivity-gated fact eligible for the Recall Challenge quiz. The
 * [value] is the real extracted answer (never LLM-authored); [siblingValues] are other real values of
 * the SAME [fieldKey] across the pool, used as plausible-but-genuine distractors so a quiz question
 * never presents a fabricated option as fact. [sourceMemoryId] is the receipt back to the reel.
 */
data class QuizFact(
    val sourceMemoryId: MemoryId,
    val cardKind: String,
    val fieldKey: String,
    val value: String,
    val siblingValues: List<String>,
)
