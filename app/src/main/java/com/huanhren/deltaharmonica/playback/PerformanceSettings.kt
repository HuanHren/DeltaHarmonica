package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.PerformanceScript
import com.huanhren.deltaharmonica.model.InstrumentLayout
import com.huanhren.deltaharmonica.model.Region

/** One immutable set of inputs for preflight and for offline simulation. */
internal data class PerformanceSettings(
    val speed: Double,
    val region: Region?,
    val semitone: Boolean?,
    val root: Boolean,
    val optimized: Boolean,
    val minimumTouchMs: Long = 1,
    val skipSemitone: Boolean = false,
    val combined: Boolean = false,
    val combinedLeadMs: Long = 40,
) {
    fun plan(script: PerformanceScript, layout: InstrumentLayout, start: Int, count: Int,
             check: () -> Unit = {}): PlaybackPlan {
        val timing = if (root) RootPlaybackTiming(optimized = optimized).let {
            it.copy(minNoteHoldMs = maxOf(it.minNoteHoldMs, minimumTouchMs))
        } else null
        return PlaybackPlanner.planForPerformance(script, layout, region, semitone, start, count,
            speed, combined = combined && !root, minimumTouchMs = minimumTouchMs,
            combinedLeadMs = combinedLeadMs, rootTiming = timing, skipSemitone = skipSemitone,
            checkActive = check)
    }
}
