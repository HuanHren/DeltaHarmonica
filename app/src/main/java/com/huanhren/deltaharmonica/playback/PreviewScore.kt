package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.message.MessageCode
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import kotlin.math.*

internal data class PreviewControl(val region: Region? = null, val semitone: Boolean? = null)

/** Keep the source script and plan intact. Drawing, seeking and PCM share the projected events. */
internal class PreviewScore private constructor(
    val script: PerformanceScript, val plan: PlaybackPlan, val simulation: PerformanceSettings? = null,
    val assumedSetup: Boolean = false,
) {
    val timeline = if (simulation == null) plan.events else plan.events.map { item ->
        item.copy(event = item.event.copy(startTimeMs = item.predictedStartMs,
            durationMs = item.predictedEndMs - item.predictedStartMs))
    }
    val notes = timeline.map { it.event }
    val duration = notes.last().let { it.startTimeMs + it.durationMs }

    fun renderStep(step: Int) = if (simulation == null) step else PlaybackSpeed.NORMAL

    // Preserve the fraction of the same note or gap across a replan, including pre-roll.
    fun remap(ms: Long, target: PreviewScore): Long {
        if (ms <= 0) return 0
        if (ms >= duration) return target.duration
        val index = firstVisible(ms)
        val note = notes[index]
        val next = target.notes[index]
        fun interpolate(from: Long, length: Long, to: Long, newLength: Long) =
            to + ((ms - from).toDouble() / length * newLength).roundToLong()
        if (ms >= note.startTimeMs) return interpolate(note.startTimeMs, note.durationMs,
            next.startTimeMs, next.durationMs)
        val from = notes.getOrNull(index - 1)?.let { it.startTimeMs + it.durationMs } ?: 0L
        val to = target.notes.getOrNull(index - 1)?.let { it.startTimeMs + it.durationMs } ?: 0L
        return interpolate(from, note.startTimeMs - from, to, next.startTimeMs - to)
    }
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
    fun plannedAt(ms: Long) = timeline.getOrNull(firstVisible(ms))?.takeIf { it.event.startTimeMs <= ms }
    fun at(ms: Long) = plannedAt(ms)?.event

    /** RootSequencePlanner orders the region stroke before the toggle. Settling leaves both up. */
    fun controlAt(ms: Long): PreviewControl? {
        val timing = plan.rootTiming ?: return null
        val next = timeline.getOrNull(firstVisible(ms)) ?: return null
        var lead = next.predictedStartMs - ms
        if (lead <= 0) return null
        fun pressed() = lead > timing.controlSlotMs - timing.controlHoldMs && lead <= timing.controlSlotMs
        if (next.semitoneSwitch) {
            if (pressed()) return PreviewControl(semitone = next.event.semitoneEnabled)
            lead -= timing.controlSlotMs
        }
        if (next.regionSwitch && pressed()) return PreviewControl(region = next.event.pitchRegion)
        return null
    }

    companion object {
        fun performance(
            script: PerformanceScript, layout: InstrumentLayout?, settings: PerformanceSettings,
            start: Int = 0, count: Int = script.events.size - start, assumedSetup: Boolean = false,
            check: () -> Unit = {},
        ): PreviewScore? {
            if (start < 0 || count !in 1..100_000 || start > script.events.size - count) return null
            val keys = layout ?: DefaultLayouts.create()
            // A local import before calibration uses the default profile without a layout fingerprint.
            // Keep real preflight errors on the plan. Only the renderer may accept this exact mapping.
            val defaultKeys = layout == null && ScriptConverter.matchesProfile(script, DefaultProfiles.delta())
            val requested = settings.plan(script, keys, start, count, check)
            // Missing display calibration can stop the normal combined-to-serial fallback.
            val plan = if (requested.hasConcurrentControls)
                settings.copy(combined = false).plan(script, keys, start, count, check) else requested
            if (plan.events.size != count || plan.errors.any {
                    it.code != MessageCode.PLAYER_ERROR_LAYOUT_REFERENCE &&
                        !(defaultKeys && it.code == MessageCode.PLAYER_ERROR_PROFILE)
                }) return null
            if (plan.estimatedTotalMs > (Long.MAX_VALUE - PlaybackSpeed.MAX) / CLOCK) return null
            return PreviewScore(script, plan, settings, assumedSetup || layout?.referenceDisplay == null)
        }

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

