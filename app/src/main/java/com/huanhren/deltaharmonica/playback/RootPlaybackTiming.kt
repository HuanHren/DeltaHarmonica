package com.huanhren.deltaharmonica.playback

/** Planning allowance for DOWN and UP transport. Runtime gaps use physical floors. */
internal const val ROOT_STROKE_DISPATCH_MARGIN_MS = 12L
internal const val ROOT_RECOVERY_WINDOW_MS = 120L
internal const val ROOT_MAX_TIMELINE_SHIFT_MS = 2_000L

/** Physical milliseconds. The Android candidate requires in-game audio calibration. */
data class RootPlaybackTiming(
    val minNoteHoldMs: Long = 45,
    val controlHoldMs: Long = 44,
    val controlSettleMs: Long = 36,
    val differentKeyGapMs: Long = 18,
    val sameKeyGapMs: Long = 42,
    val maxDownLatenessMs: Long = 40,
    val optimized: Boolean = false,
) {
    init {
        require(minNoteHoldMs in 1..500)
        require(controlHoldMs in 1..500 && controlSettleMs in 1..500)
        require(differentKeyGapMs in 1..500 && sameKeyGapMs in differentKeyGapMs..500)
        require(maxDownLatenessMs in 1..500)
    }

    // The reserve absorbs transport jitter. Physical hold, settling and gap floors never shrink.
    internal val dispatchMarginMs get() = if (optimized) 8L else ROOT_STROKE_DISPATCH_MARGIN_MS
    val controlSlotMs: Long get() = controlHoldMs + controlSettleMs + dispatchMarginMs

    internal fun gapBeforeControls(sameKey: Boolean, setupMs: Long): Long =
        if (sameKey) maxOf(differentKeyGapMs, sameKeyGapMs - setupMs) else differentKeyGapMs

    internal fun plannedGap(sameKey: Boolean, setupMs: Long): Long =
        gapBeforeControls(sameKey, setupMs - (setupMs / controlSlotMs) * dispatchMarginMs) + dispatchMarginMs
}
