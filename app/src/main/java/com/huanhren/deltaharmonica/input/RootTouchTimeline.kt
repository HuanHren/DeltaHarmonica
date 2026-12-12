package com.huanhren.deltaharmonica.input

internal data class RootStroke(
    val x: Float,
    val y: Float,
    val startMs: Long,
    val durationMs: Long,
    val target: RootInputTarget? = null,
    val afterReleaseOf: Int? = null,
) {
    val endMs: Long get() = startMs + durationMs
}
internal enum class RootTouchKind { DOWN, UP, CANCEL }
internal class RootDispatchDenied : Exception()
internal class RootDispatchSuppressed(val reason: Exception) : Exception()
internal class RootTransportInterrupted : Exception()
private class RootDownLate : Exception()

internal data class RootTouchOutcome(
    val status: String,
    val noteDown: Long?,
    val noteUp: Long?,
    val uncertainPointerIds: Set<Int>? = null,
) {
    val completed get() = status == "OK"
}

internal enum class RootDispatchEvidence { DISPATCHER_ACCEPTED, REJECTED, SUPPRESSED, UNKNOWN }

internal data class RootDispatchAttempt(
    val action: RootTouchKind,
    val pointerId: Int,
    val target: RootInputTarget?,
    val plannedAtMs: Long?,
    val dispatchedAtMs: Long,
)

internal interface RootDispatchTrace {
    fun begin(attempt: RootDispatchAttempt)
    fun end(evidence: RootDispatchEvidence, returnedAtMs: Long)
}

/** Each stroke keeps its own deadline based on the timestamp of its actual DOWN. */
internal object RootTouchTimeline {
    fun play(
        strokes: List<RootStroke>,
        now: () -> Long,
        waitUntil: (Long) -> Unit,
        scheduledStartMs: Long? = null,
        maxDownLatenessMs: Long = Long.MAX_VALUE,
        sequential: Boolean = false,
        settlingSlackMs: Long = 0L,
        trace: RootDispatchTrace? = null,
        emit: (RootTouchKind, Int, Map<Int, RootStroke>, Long, Long) -> Boolean,
    ): RootTouchOutcome {
        val typed = strokes.any { it.target != null }
        if (typed && !RootInputConstraints.accepts(strokes)) return RootTouchOutcome("FAILED", null, null)
        val pending = strokes.indices.sortedBy { strokes[it].startMs }.toMutableList()
        val active = linkedMapOf<Int, RootStroke>()
        val deadlines = mutableMapOf<Int, Long>()
        val confirmedReleases = if (typed) LongArray(strokes.size) { Long.MIN_VALUE } else null
        var pendingUp: Int? = null
        val start = scheduledStartMs ?: now()
        val note = strokes.lastIndex
        var downTime = start
        var noteDown: Long? = null
        var noteUp: Long? = null
        var nextClearDown = start

        fun dispatch(kind: RootTouchKind, id: Int, time: Long): Boolean {
            if (trace == null) return emit(kind, id, active, downTime, time)
            val stroke = strokes[id]
            val planned = when (kind) {
                RootTouchKind.DOWN -> start + stroke.startMs
                RootTouchKind.UP -> start + stroke.endMs
                RootTouchKind.CANCEL -> null
            }
            trace.begin(RootDispatchAttempt(kind, id, stroke.target, planned, time))
            var evidence = RootDispatchEvidence.UNKNOWN
            try {
                return emit(kind, id, active, downTime, time).also {
                    if (it) evidence = RootDispatchEvidence.DISPATCHER_ACCEPTED
                }
            } catch (denied: RootDispatchDenied) {
                evidence = RootDispatchEvidence.REJECTED
                throw denied
            } catch (suppressed: RootDispatchSuppressed) {
                evidence = RootDispatchEvidence.SUPPRESSED
                throw suppressed
            } finally {
                trace.end(evidence, now())
            }
        }

        fun up(id: Int, time: Long) {
            pendingUp = id
            check(dispatch(RootTouchKind.UP, id, time))
            pendingUp = null
            if (id == note) noteUp = time
            active.remove(id)
            deadlines.remove(id)
            if (confirmedReleases != null) confirmedReleases[id] = now()
            if (sequential && !typed) {
                pending.firstOrNull()?.let { next ->
                    val settle = strokes[next].startMs - strokes[id].startMs - strokes[id].durationMs
                    check(settle >= 0)
                    nextClearDown = now() + (settle - settlingSlackMs).coerceAtLeast(0L)
                }
            }
        }

        fun earliestDown(id: Int, planned: Long): Long {
            val candidate = strokes[id]
            if (!typed) {
                return if (sequential && active.isNotEmpty()) Long.MAX_VALUE else maxOf(planned, nextClearDown)
            }
            val target = checkNotNull(candidate.target)
            if (active.values.any { !RootInputConstraints.permitsOverlap(target, checkNotNull(it.target)) }) {
                return Long.MAX_VALUE
            }
            val predecessor = candidate.afterReleaseOf ?: return planned
            val confirmedAt = checkNotNull(confirmedReleases)[predecessor]
            if (confirmedAt == Long.MIN_VALUE) return Long.MAX_VALUE
            val settle = (candidate.startMs - strokes[predecessor].endMs - settlingSlackMs).coerceAtLeast(0L)
            return maxOf(planned, confirmedAt + settle)
        }

        fun release(status: String): RootTouchOutcome {
            val cancelled = active.isEmpty() || runCatching {
                dispatch(RootTouchKind.CANCEL, active.keys.first(), now())
            }.getOrDefault(false)
            if (!cancelled) return RootTouchOutcome("UNCONFIRMED", noteDown, noteUp, active.keys.toSet())
            active.clear()
            deadlines.clear()
            return RootTouchOutcome(status, noteDown, noteUp)
        }

        fun interrupted(status: String): RootTouchOutcome {
            // Complete the note normally. Cancel partially performed control strokes.
            if (note in active && noteDown != null && pendingUp == null) { val _ = runCatching { up(note, now()) } }
            return release(status)
        }

        try {
            while (pending.isNotEmpty() || active.isNotEmpty()) {
                var nextDown = pending.firstOrNull()
                var downAt = nextDown?.let { earliestDown(it, start + strokes[it].startMs) } ?: Long.MAX_VALUE
                if (typed) {
                    for (i in 1 until pending.size) {
                        val candidate = pending[i]
                        val readyAt = earliestDown(candidate, start + strokes[candidate].startMs)
                        if (readyAt < downAt) {
                            nextDown = candidate
                            downAt = readyAt
                        }
                    }
                }
                val nextUp = deadlines.minByOrNull { it.value }
                val upAt = nextUp?.value ?: Long.MAX_VALUE
                check(minOf(downAt, upAt) != Long.MAX_VALUE)
                waitUntil(minOf(downAt, upAt))
                val time = now()
                if (upAt <= downAt) {
                    up(checkNotNull(nextUp).key, time)
                } else {
                    val id = checkNotNull(nextDown)
                    val plannedDown = start + strokes[id].startMs
                    if (time - plannedDown > maxDownLatenessMs) throw RootDownLate()
                    pending.remove(id)
                    val stroke = strokes[id]
                    if (active.isEmpty()) downTime = time
                    active[id] = stroke
                    deadlines[id] = time + stroke.durationMs
                    try {
                        check(dispatch(RootTouchKind.DOWN, id, time))
                    } catch (e: RootDispatchDenied) {
                        active.remove(id)
                        deadlines.remove(id)
                        throw e
                    } catch (e: RootDispatchSuppressed) {
                        // The watchdog vetoed this DOWN before the native call began.
                        active.remove(id)
                        deadlines.remove(id)
                        throw e.reason
                    }
                    if (sequential || typed) deadlines[id] = now() + stroke.durationMs
                    if (id == note) noteDown = time
                }
            }
        } catch (_: InterruptedException) {
            return interrupted("STOPPED")
        } catch (_: RootTransportInterrupted) {
            return interrupted("TRANSPORT")
        } catch (_: RootDownLate) {
            return release("LATE")
        } catch (_: Exception) {
            return release("FAILED")
        }
        return RootTouchOutcome("OK", noteDown, noteUp)
    }
}
