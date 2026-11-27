package app.munin.feature.reflection.weekly

import app.munin.feature.reflection.WeeklyComparison

data class WeeklyUiState(
    val loading: Boolean = true,
    val comparison: WeeklyComparison? = null,
    /** True when there isn't yet two weeks of history to compare honestly. */
    val insufficientHistory: Boolean = false,
    /**
     * True when the comparison could not be computed at all.
     *
     * A FIRST-CLASS state, for the same reason Recall has one: without it a failed query
     * leaves `loading` true forever and the screen sits on "Comparing your weeks…" indefinitely,
     * which tells the user nothing and looks like their data is missing rather than unreadable.
     */
    val failed: Boolean = false,
    /** The change in words. Null while it is being written, or when there is nothing to compare. */
    val story: WeeklyStory? = null,
    /** True while the words are being written; the numbers are already on screen. */
    val writingStory: Boolean = false,
)
