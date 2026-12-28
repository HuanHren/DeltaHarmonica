package com.huanhren.deltaharmonica.playback

/**
 * Reallocate time only inside a short run of clipped switch transitions.
 * First try the following note, then balance unresolved pairs between nearby sustains.
 * All times here are scaled device milliseconds, including the pre-roll.
 */
internal object RootHoldRecovery {
    private const val MAX_RUN = 4
    private const val MAX_SHIFT_MS = 32L
    private const val MAX_ADVANCE_MS = 64L
    private const val MAX_PHASE_MS = 72L

    fun apply(
        events: MutableList<PlannedEvent>,
        durations: LongArray,
        timing: RootPlaybackTiming,
        preRoll: Long,
        minimumAt: (Int) -> Long,
        checkActive: () -> Unit,
    ) {
        fun hold(i: Int) = events[i].predictedEndMs - events[i].predictedStartMs
        fun needsTime(i: Int): Boolean {
            val next = events[i + 1]
            return (next.regionSwitch || next.semitoneSwitch) && 2 * hold(i) < durations[i]
        }

        val gains = LongArray(MAX_RUN)
        var index = 0
        while (index < events.lastIndex - 1) {
            if (index % 1024 == 0) checkActive()
            if (!needsTime(index)) {
                index++
                continue
            }
            val first = index
            do {
                index++
                if (index % 1024 == 0) checkActive()
            } while (index < events.lastIndex && needsTime(index))
            val size = index - first
            // Never borrow beyond the selection, move the final attack, or propagate a long backlog.
            if (index == events.lastIndex || size > MAX_RUN) continue
            val following = events[index]
            val anchor = events[index + 1]
            val setup = timing.controlSlotMs *
                ((if (anchor.regionSwitch) 1 else 0) + (if (anchor.semitoneSwitch) 1 else 0))
            val gap = timing.plannedGap(following.event.noteKeyId == anchor.event.noteKeyId, setup)
            val rest = (anchor.predictedStartMs - setup - gap - following.predictedEndMs).coerceAtLeast(0L)
            val held = hold(index)
            // Use silence first. Leave at least 60% of the score duration, 5/6 of the
            // existing hold and the pitch-specific minimum when taking time from a sustain.
            val floor = maxOf(minimumAt(index), (durations[index] * 3 + 4) / 5, held - held / 6)
            var budget = minOf(MAX_SHIFT_MS, rest + (held - floor).coerceAtLeast(0L))
            for (i in first..index) {
                val event = events[i]
                budget = minOf(budget, (events[i + 1].predictedStartMs - event.predictedStartMs) / 5)
                if (i > first) {
                    val delay = event.predictedStartMs - event.requestedStartMs - preRoll
                    budget = minOf(budget, MAX_PHASE_MS - delay)
                }
            }
            if (budget <= 0) continue

            // Fairly share scarce milliseconds across consecutive short notes.
            // Reach half length first, then leave a little headroom for short strokes.
            gains.fill(0)
            fun distribute(percent: Int) {
                while (budget > 0) {
                    var changed = false
                    for (j in 0 until size) {
                        val i = first + j
                        if ((hold(i) + gains[j]) * 100 >= durations[i] * percent) continue
                        gains[j]++
                        changed = true
                        if (--budget == 0L) return
                    }
                    if (!changed) break
                }
            }
            distribute(50)
            distribute(54)
            var shift = 0L
            for (j in 0 until size) {
                val e = events[first + j]
                events[first + j] = e.copy(predictedStartMs = e.predictedStartMs + shift,
                    predictedEndMs = e.predictedEndMs + shift + gains[j])
                shift += gains[j]
            }
            events[index] = following.copy(predictedStartMs = following.predictedStartMs + shift,
                predictedEndMs = following.predictedEndMs + minOf(rest, shift))
        }

        balancePairs(events, durations, timing, preRoll, minimumAt, checkActive)
        // Budget for real stalls only. Keep short strokes and the selected endpoint intact.
        for (i in 0 until events.lastIndex) {
            if (i % 1024 == 0) checkActive()
            val held = hold(i)
            if (held < 200L) continue
            val floor = maxOf(minimumAt(i), (durations[i] * 3 + 4) / 5)
            val available = minOf(48L, held / 10, held - floor)
            if (available > 0) events[i] = events[i].copy(recoverableHoldMs = available)
        }
    }

    /**
     * A double change followed by another switch can consume more than a beat.
     * Look at most two neighbours on either side. Keep all intervening control
     * slots, and commit only if both notes reach half length inside the phase bounds.
     */
    private fun balancePairs(
        events: MutableList<PlannedEvent>,
        durations: LongArray,
        timing: RootPlaybackTiming,
        preRoll: Long,
        minimumAt: (Int) -> Long,
        checkActive: () -> Unit,
    ) {
        fun hold(i: Int) = events[i].predictedEndMs - events[i].predictedStartMs
        fun phase(i: Int) = events[i].predictedStartMs - events[i].requestedStartMs - preRoll
        fun silence(i: Int): Long {
            val next = events[i + 1]
            val controls = (if (next.regionSwitch) 1 else 0) + (if (next.semitoneSwitch) 1 else 0)
            val setup = controls * timing.controlSlotMs
            val gap = timing.plannedGap(events[i].event.noteKeyId == next.event.noteKeyId, setup)
            return (next.predictedStartMs - events[i].predictedEndMs - setup - gap).coerceAtLeast(0L)
        }
        fun spare(i: Int): Long {
            val held = hold(i)
            val floor = maxOf(minimumAt(i), (durations[i] * 3 + 4) / 5, held - held / 6)
            val span = events[i + 1].predictedStartMs - events[i].predictedStartMs
            return minOf(span / 5, silence(i) + (held - floor).coerceAtLeast(0L))
        }
        fun move(i: Int, start: Long, end: Long) {
            val note = events[i]
            events[i] = note.copy(predictedStartMs = note.predictedStartMs + start,
                predictedEndMs = note.predictedEndMs + end)
        }
        var occupiedThrough = -1
        for (i in 1 until events.lastIndex - 2) {
            if (i % 1024 == 0) checkActive()
            val next = events[i + 1]
            val after = events[i + 2]
            if (!next.regionSwitch || !next.semitoneSwitch || !(after.regionSwitch || after.semitoneSwitch)) continue
            val firstNeed = (durations[i] + 1) / 2 - hold(i)
            val secondNeed = (durations[i + 1] + 1) / 2 - hold(i + 1)
            if (firstNeed <= 0 || secondNeed <= 0) continue
            val total = firstNeed + secondNeed
            val r = i + 2
            val right = spare(r)
            val extra = if (r + 1 < events.lastIndex) minOf(spare(r + 1), MAX_PHASE_MS - phase(r + 1)) else 0L
            val maxLater = minOf(right + extra.coerceAtLeast(0L), MAX_PHASE_MS - phase(r))
            if (maxLater < 0) continue

            // Prefer the closest sustain. A short neighbour can move intact with the pair.
            for (left in i - 1 downTo maxOf(0, i - 2, occupiedThrough + 1)) {
                val capacity = minOf(spare(left), (left + 1..i).minOf { MAX_ADVANCE_MS + phase(it) },
                    MAX_ADVANCE_MS + phase(i + 1) + firstNeed, total)
                val required = maxOf(0L, total - maxLater, phase(i + 1) + firstNeed - MAX_PHASE_MS)
                if (capacity < required) continue
                val advance = ((total + phase(r) + phase(i)) / 2).coerceIn(required, capacity)
                val delay = total - advance
                val carry = (delay - right).coerceAtLeast(0L)
                move(left, 0, -(advance - silence(left)).coerceAtLeast(0L))
                for (k in left + 1 until i) move(k, -advance, -advance)
                move(i, -advance, firstNeed - advance)
                move(i + 1, firstNeed - advance, delay)
                move(r, delay, carry + minOf(delay - carry, silence(r)))
                if (carry > 0) move(r + 1, carry, minOf(carry, silence(r + 1)))
                occupiedThrough = if (carry > 0) r + 1 else r
                break
            }
        }
    }
}
