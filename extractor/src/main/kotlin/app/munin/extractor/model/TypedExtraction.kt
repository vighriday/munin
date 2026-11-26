package app.munin.extractor.model

import app.munin.core.model.Asserted

data class GeoPoint(val lat: Double, val lng: Double)

/**
 * Polymorphic typed-extraction payload — a sealed hierarchy so the UI can render
 * exhaustively. Every field is an [Asserted] so it carries its
 * own confidence + provenance. Includes `Opinion` (cross-document reconciliation).
 */
sealed interface TypedExtraction {
    data class Recipe(
        val ingredients: List<Asserted<String>>,
        val steps: List<Asserted<String>>,
        val servings: Asserted<Int>? = null,
        /** The dish's name, which the Card shows as its title. */
        val title: Asserted<String>? = null,
    ) : TypedExtraction

    data class Workout(
        val exercises: List<Asserted<String>>,
        val sets: Asserted<Int>? = null,
        val durationMin: Asserted<Int>? = null,
        val title: Asserted<String>? = null,
    ) : TypedExtraction

    data class Product(
        val name: Asserted<String>? = null,
        val price: Asserted<String>? = null,
        val url: Asserted<String>? = null,
    ) : TypedExtraction

    data class Place(
        val name: Asserted<String>? = null,
        val address: Asserted<String>? = null,
        val geo: Asserted<GeoPoint>? = null,
    ) : TypedExtraction

    data class Tutorial(
        val steps: List<Asserted<String>>,
        val toolsNeeded: List<Asserted<String>>,
        val title: Asserted<String>? = null,
    ) : TypedExtraction

    data class Opinion(
        val subject: Asserted<String>? = null,
        val stance: Asserted<String>? = null,
        val reasons: List<Asserted<String>> = emptyList(),
    ) : TypedExtraction

    /** No typed schema matched — the content is `OTHER`. */
    data object Untyped : TypedExtraction
}
