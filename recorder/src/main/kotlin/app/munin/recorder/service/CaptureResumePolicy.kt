package app.munin.recorder.service

/** What to do about capture when the accessibility service connects in a new process. */
internal enum class CaptureResume {
    /** The user left capture off. */
    STAY_OFF,

    /** The user left capture on and its notification can show, so it comes back. */
    RESUME,

    /** The user left capture on, but no notification can show, so it must not run. */
    HOLD_WITHOUT_INDICATOR,
}

/** Capture returns after a process death only with its notification. Never silently. */
internal object CaptureResumePolicy {
    fun decide(
        wanted: Boolean,
        indicatorVisible: Boolean,
    ): CaptureResume =
        when {
            !wanted -> CaptureResume.STAY_OFF
            indicatorVisible -> CaptureResume.RESUME
            else -> CaptureResume.HOLD_WITHOUT_INDICATOR
        }
}
