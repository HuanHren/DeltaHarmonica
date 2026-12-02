package com.huanhren.deltaharmonica.input

import com.huanhren.deltaharmonica.model.Region

/** The IDs are part of the private sequence wire format. */
internal enum class RootInputTarget(val wireId: Int) {
    NOTE_1(0), NOTE_2(1), NOTE_3(2), NOTE_4(3), NOTE_5(4), NOTE_6(5), NOTE_7(6), NOTE_8(7),
    LOW(8), NATURAL(9), HIGH(10), SEMITONE(11);

    val isNote: Boolean get() = wireId < 8

    companion object {
        fun note(slot: Int): RootInputTarget = entries[slot.also { require(it in 0..7) }]

        fun region(region: Region): RootInputTarget = when (region) {
            Region.LOW -> LOW
            Region.NATURAL -> NATURAL
            Region.HIGH -> HIGH
        }

        fun fromWire(id: Int): RootInputTarget? = entries.getOrNull(id)
    }
}

/** A note and one control can coexist. Every other pair shares an exclusive channel. */
internal object RootInputConstraints {
    fun permitsOverlap(a: RootInputTarget, b: RootInputTarget): Boolean = a.isNote != b.isNote

    fun accepts(strokes: List<RootStroke>): Boolean {
        if (strokes.size !in 1..3 || strokes.none { it.startMs == 0L }) return false
        for ((index, stroke) in strokes.withIndex()) {
            val target = stroke.target ?: return false
            if (target.isNote != (index == strokes.lastIndex)) return false
            if (!stroke.x.isFinite() || !stroke.y.isFinite() || stroke.x < 0 || stroke.y < 0) return false
            if (stroke.startMs !in 0..MAX_GESTURE_DURATION_MS || stroke.durationMs !in 1..MAX_GESTURE_DURATION_MS) return false
            stroke.afterReleaseOf?.let { before ->
                val prerequisite = strokes.getOrNull(before) ?: return false
                if (prerequisite.target?.isNote != false || prerequisite.durationMs <= 0 ||
                    prerequisite.startMs !in 0..stroke.startMs ||
                    prerequisite.durationMs > stroke.startMs - prerequisite.startMs
                ) return false
            }
            for (previous in 0 until index) {
                val other = strokes[previous]
                if (stroke.x == other.x && stroke.y == other.y) return false
                if (!permitsOverlap(target, checkNotNull(other.target)) &&
                    stroke.startMs < other.endMs && other.startMs < stroke.endMs
                ) return false
            }
        }
        return true
    }

    fun follows(step: RootSequenceStep, previous: RootSequenceStep?): Boolean =
        previous == null || (step.firstDownAtMs >= previous.releaseAtMs + step.minGapMs &&
            (step.sourceIndex == null || previous.sourceIndex == null || step.sourceIndex > previous.sourceIndex))
}
