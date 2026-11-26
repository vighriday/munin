package app.munin.extractor.internal

import app.munin.core.model.Asserted
import app.munin.core.model.ConfidenceBand
import app.munin.core.model.MemoryId
import app.munin.extractor.model.TypedExtraction
import app.munin.vault.CardFieldRecord
import app.munin.vault.CardWriter
import javax.inject.Inject

/**
 * Flattens the extractor's [TypedExtraction] into per-field [CardFieldRecord]s and hands them to the
 * vault's [CardWriter] to persist — the piece that closes the gap where typed structure was produced
 * and then discarded. Honors the under-claim discipline: a field with a null value or a
 * SUPPRESSED-band confidence is dropped, so a Card never surfaces a claim the extractor didn't make.
 */
class CardFieldWriter
    @Inject
    constructor(
        private val cardWriter: CardWriter,
    ) {
        suspend fun write(
            memoryId: MemoryId,
            typed: TypedExtraction,
        ) {
            cardWriter.write(memoryId, flatten(typed))
        }

        /** Pure flatten — exposed for unit testing without a persistence layer. */
        fun flatten(typed: TypedExtraction): List<CardFieldRecord> {
            val out = mutableListOf<CardFieldRecord>()
            val kind = kindOf(typed)

            fun add(
                key: String,
                field: Asserted<*>?,
                index: Int = 0,
            ) {
                recordFor(kind, key, field, index)?.let { out += it }
            }

            fun addList(
                key: String,
                fields: List<Asserted<*>>,
            ) {
                fields.forEachIndexed { i, f -> add(key, f, i) }
            }

            when (typed) {
                is TypedExtraction.Recipe -> {
                    // A title is stored as `name`, the field the Card reads its headline from.
                    add("name", typed.title)
                    addList("ingredient", typed.ingredients)
                    addList("step", typed.steps)
                    add("servings", typed.servings)
                }
                is TypedExtraction.Workout -> {
                    add("name", typed.title)
                    addList("exercise", typed.exercises)
                    add("sets", typed.sets)
                    add("durationMin", typed.durationMin)
                }
                is TypedExtraction.Product -> {
                    add("name", typed.name)
                    add("price", typed.price)
                    add("url", typed.url)
                }
                is TypedExtraction.Place -> {
                    add("name", typed.name)
                    add("address", typed.address)
                    add("geo", typed.geo)
                }
                is TypedExtraction.Tutorial -> {
                    add("name", typed.title)
                    addList("step", typed.steps)
                    addList("tool", typed.toolsNeeded)
                }
                is TypedExtraction.Opinion -> {
                    add("subject", typed.subject)
                    add("stance", typed.stance)
                    addList("reason", typed.reasons)
                }
                TypedExtraction.Untyped -> Unit // nothing typed to persist
            }
            return out
        }

        /** Build a record, or null if the field is absent or SUPPRESSED (nothing claimed). */
        private fun recordFor(
            kind: String,
            key: String,
            field: Asserted<*>?,
            index: Int,
        ): CardFieldRecord? {
            val a = field ?: return null
            val value = a.value ?: return null
            if (a.confidence.band == ConfidenceBand.SUPPRESSED) return null
            val prov = a.provenance
            return CardFieldRecord(
                cardKind = kind,
                fieldKey = key,
                valueText = value.toString(),
                valueNum = (value as? Number)?.toDouble(),
                listIndex = index,
                confidence = a.confidence.value,
                modality = prov.modality.name,
                modelId = prov.modelId,
                extractorVersion = prov.extractorVersion,
                signalState = a.signalState.name,
                capturedAtMs = prov.capturedAt.toEpochMilli(),
                runnerTier = prov.runnerTier,
                routingReasons = prov.routingReasons,
            )
        }

        private fun kindOf(typed: TypedExtraction): String =
            when (typed) {
                is TypedExtraction.Recipe -> "RECIPE"
                is TypedExtraction.Workout -> "WORKOUT"
                is TypedExtraction.Product -> "PRODUCT"
                is TypedExtraction.Place -> "PLACE"
                is TypedExtraction.Tutorial -> "TUTORIAL"
                is TypedExtraction.Opinion -> "OPINION"
                TypedExtraction.Untyped -> "GENERIC"
            }
    }
