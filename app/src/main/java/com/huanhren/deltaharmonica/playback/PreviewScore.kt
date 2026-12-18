package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import kotlin.math.*

/** Score time stays in the MIDI domain. Gesture lead, hold floors and dispatch drift are input-only. */
internal class PreviewScore private constructor(val script: PerformanceScript, val plan: PlaybackPlan) {
    val notes = plan.events.map { it.event }
    val duration = script.events.last().let { it.startTimeMs + it.durationMs }
    val low = (notes.minOf { it.midiNote } - 1).coerceAtLeast(0)
    val high = (notes.maxOf { it.midiNote } + 1).coerceAtMost(127)
    val rows = high - low + 1
    val meter = MeasureGrid(script)
    val folded = notes.count { it.beforeOctave != null }
    // Fixed cost for overview redraws, independent of score length.
    val overview = IntArray(384 * rows).apply {
        for (n in notes) {
            val start = (n.startTimeMs * 384.0 / duration).toInt().coerceAtMost(383)
            val end = ((n.startTimeMs + n.durationMs) * 384.0 / duration).toInt().coerceAtMost(383)
            for (x in start..end) this[(high - n.midiNote) * 384 + x]++
        }
    }

    fun firstVisible(ms: Long): Int {
        var left = 0
        var right = notes.size
        while (left < right) {
            val mid = (left + right) ushr 1
            val n = notes[mid]
            if (n.startTimeMs + n.durationMs <= ms) left = mid + 1 else right = mid
        }
        return left
    }
    fun plannedAt(ms: Long) = plan.events.getOrNull(firstVisible(ms))?.takeIf { it.event.startTimeMs <= ms }
    fun at(ms: Long) = plannedAt(ms)?.event

    companion object {
        fun prepare(script: PerformanceScript, layout: InstrumentLayout?, skip: Boolean, check: () -> Unit = {}): PreviewScore? {
            val last = script.events.lastOrNull() ?: return null
            // Keep the frame-to-score calculations safe even for imported JSON.
            if (last.startTimeMs + last.durationMs > (Long.MAX_VALUE - PlaybackSpeed.MAX) / CLOCK) return null
            val keys = layout ?: DefaultLayouts.create()
            val plan = PlaybackPlanner.plan(script, keys, Region.NATURAL, false, 0, script.events.size, 1.0,
                controlMs = 1, settleMs = 0, gestureOverheadMs = 0, skipSemitone = skip, checkActive = check)
            if (plan.events.isEmpty()) return null
            return PreviewScore(script, plan)
        }
    }
}

internal class RollWindow(duration: Long, position: Long, zoom: Float) {
    val span = min(duration, (6000 / zoom).roundToLong()).coerceAtLeast(1)
    val left = (position - span / 3).coerceIn(0L, (duration - span).coerceAtLeast(0))
    fun fraction(time: Long) = (time - left).toFloat() / span
    fun time(fraction: Float) = left + (span * fraction.coerceIn(0f, 1f)).roundToLong()
}

/** Tempo changes preserve fractional measures. A meter change starts a new measure. */
internal class MeasureGrid(script: PerformanceScript) {
    private data class Segment(val start: Long, val bar: Double, val length: Double)
    private val segments = buildList {
        var quarter = 500.0
        var beats = 4.0
        var bar = 0.0
        var prior = 0L
        val tempos = script.tempos.associateBy { it.startTimeMs }
        val signatures = script.timeSignatures.associateBy { it.startTimeMs }
        for (t in (tempos.keys + signatures.keys + 0L).sorted()) {
            bar += (t - prior) / (quarter * beats)
            signatures[t]?.let {
                beats = it.numerator * 4.0 / it.denominator
                bar = ceil(bar - .00001)
            }
            tempos[t]?.let { quarter = it.microsecondsPerQuarter / 1000.0 }
            add(Segment(t, bar, quarter * beats))
            prior = t
        }
    }

    fun visible(window: RollWindow): List<Pair<Long, Long>> = buildList {
        val index = segments.binarySearchBy(window.left) { it.start }.let { if (it < 0) -it - 2 else it }
        for (i in index until segments.size) {
            val s = segments[i]
            val limit = min(window.left + window.span, (segments.getOrNull(i + 1)?.start ?: Long.MAX_VALUE) - 1)
            if (s.start > limit || size >= 64) break
            var bar = ceil(s.bar + max(0L, window.left - s.start) / s.length)
            val stride = ceil(window.span / (s.length * 12)).coerceAtLeast(1.0)
            while (size < 64) {
                val ms = s.start + ((bar - s.bar) * s.length).roundToLong()
                if (ms > limit) break
                add(ms to bar.toLong() + 1)
                bar += stride
            }
        }
    }
}

