package app.munin.recorder.projection.internal

/**
 * DRM / secure-surface detection. DRM-protected surfaces render BLACK to MediaProjection —
 * the OS blanks them. We detect an all-black / near-zero-variance luma field and mark the span
 * `vision_unavailable` rather than emitting garbage OCR/tags. Pure over a downsampled luma array so it
 * is JVM-testable with no Android `Bitmap` — the Android `Image → luma` reduction lives in the
 * controller, and hands this detector the reduced array.
 */
object SecureSurfaceDetector {
    // A near-black overall frame is a blanked/DRM surface REGARDLESS of a few bright chrome pixels
    // (a playback bar, a close button, a subtitle, status-bar clock). This floor is deliberately the
    // dominant test — requiring low variance too (an AND) would fail OPEN on a mostly-black DRM frame
    // carrying any bright overlay, letting the pipeline OCR/vision a blanked surface.
    // Fail-closed: when in doubt, treat it as unavailable.
    private const val BLACK_MEAN_FLOOR = 8.0 // mean below this = a blanked/DRM surface, period
    private const val DARK_MEAN_FLOOR = 20.0 // a merely-dark frame …
    private const val VARIANCE_FLOOR = 12.0 // … only counts as blank if it is ALSO near-flat

    /**
     * True when the frame is a blanked secure surface — skip vision/OCR. A frame is blank if its mean
     * luma is near-black (dominant signal, overlay-robust), OR it is dark AND near-flat. The OR on the
     * near-black case is what closes the DRM-with-bright-overlay hole.
     */
    fun isSecureOrBlank(luma: IntArray): Boolean {
        if (luma.isEmpty()) return true
        var sum = 0.0
        for (v in luma) sum += v
        val mean = sum / luma.size
        if (mean < BLACK_MEAN_FLOOR) return true // near-black overall → blanked, ignore bright chrome
        var varSum = 0.0
        for (v in luma) {
            val d = v - mean
            varSum += d * d
        }
        val variance = varSum / luma.size
        return mean < DARK_MEAN_FLOOR && variance < VARIANCE_FLOOR
    }
}
