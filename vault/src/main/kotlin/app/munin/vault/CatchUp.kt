package app.munin.vault

import kotlinx.coroutines.flow.StateFlow

/**
 * The foreground catch-up's progress, for Home: how many waiting reels are left to read, how many it has
 * read this time, and whether an on-device model is doing the reading.
 */
data class CatchUpProgress(
    val running: Boolean = false,
    val remaining: Int = 0,
    val done: Int = 0,
    /** Gemini Nano or Gemma can run now, so the reels are read on this phone. */
    val onThisPhone: Boolean = false,
)

/** Follows the foreground catch-up. */
interface CatchUpStatus {
    val progress: StateFlow<CatchUpProgress>
}
