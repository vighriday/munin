package app.munin.vault

import app.munin.core.common.AppResult

/**
 * Removes excluded content that older builds saved. They stored a reel's span, with its creator and
 * caption, before classifying it, so a reel classified EXCLUDED left its content behind with no memory.
 */
interface ExcludedContentScrubber {
    /**
     * Checks the caption of every span with no memory and clears the content of those [isExcluded]
     * matches, along with their queued jobs. The record that a reel was watched stays. Returns how many
     * spans were scrubbed.
     */
    suspend fun scrub(isExcluded: (String) -> Boolean): AppResult<Int>
}
