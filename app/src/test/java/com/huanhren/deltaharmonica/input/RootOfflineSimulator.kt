package com.huanhren.deltaharmonica.input

import com.huanhren.deltaharmonica.playback.ROOT_RECOVERY_WINDOW_MS
import com.huanhren.deltaharmonica.playback.ROOT_STROKE_DISPATCH_MARGIN_MS
import java.io.File
import java.util.UUID

/** Runs the real upload and scheduler with a monotonic virtual clock and no Android backend. */
internal object RootOfflineSimulator {
    enum class Fault { STOP, DISCONNECT, LOST_DOWN_ACK, LOST_UP_ACK, UNCONFIRMED_CANCEL }

    data class Result(
        val outcome: RootSequenceOutcome,
        val elapsedMs: Long,
        val dispatches: Int,
        val peakActive: Int,
        val activeAtEnd: Int,
    )

    fun reportCsv(name: String): File? = System.getenv("DH_ROOT_SIM_REPORT_DIR")?.let {
        File(it).apply { mkdirs() }.resolve("$name.csv")
    }

    fun replay(
        steps: List<RootSequenceStep>,
        sessionId: String = UUID.randomUUID().toString(),
        dispatchCostMs: Long = 2,
        fault: Fault? = null,
        faultStep: Int = 0,
        csv: File? = null,
    ): Result {
        require(RootSequenceProtocol.validSessionId(sessionId) && dispatchCostMs >= 0)
        val upload = RootSequenceUpload(steps.size, requireTyped = true)
        for (start in steps.indices step RootSequenceProtocol.CHUNK_SIZE) {
            val end = minOf(steps.size, start + RootSequenceProtocol.CHUNK_SIZE)
            check(upload.append(start, steps.subList(start, end).joinToString("~", transform = RootSequenceProtocol::encode)))
        }
        val committed = requireNotNull(upload.commit())
        val trace = csv?.bufferedWriter()
        var clock = 0L
        var dispatched = 0
        var peakActive = 0
        val active = linkedMapOf<Int, RootStroke>()
        var injectedFault = false
        var stepIndex = 0
        try {
            trace?.appendLine("session,event,pointer,source,target,action,planned_ms,ready_ms,dispatch_ms,ack_ms,dependency,result,release,constraints")
            val outcome = RootSequenceTimeline.play(
                committed, { clock }, { deadline -> clock = maxOf(clock, deadline); 0L },
                playGesture = { error("A committed sequence needs an absolute deadline") },
                onNote = { _, _ -> stepIndex++ },
                playTimedGesture = { step, start ->
                    var ready = start
                    RootTouchTimeline.play(
                        step.strokes, { clock }, { deadline ->
                            ready = deadline
                            if (stepIndex == faultStep && active.isNotEmpty() && !injectedFault) {
                                when (fault) {
                                    Fault.STOP -> throw InterruptedException()
                                    Fault.DISCONNECT -> throw RootTransportInterrupted()
                                    else -> Unit
                                }
                            }
                            clock = maxOf(clock, deadline)
                        },
                        scheduledStartMs = start,
                        maxDownLatenessMs = step.maxLatenessMs + ROOT_RECOVERY_WINDOW_MS,
                        settlingSlackMs = ROOT_STROKE_DISPATCH_MARGIN_MS,
                    ) { kind, id, pointers, _, at ->
                        val stroke = pointers.getValue(id)
                        val target = requireNotNull(stroke.target)
                        val injectHere = stepIndex == faultStep && !injectedFault && target.isNote
                        val lost = when (kind) {
                            RootTouchKind.DOWN -> injectHere && (fault == Fault.LOST_DOWN_ACK || fault == Fault.UNCONFIRMED_CANCEL)
                            RootTouchKind.UP -> injectHere && fault == Fault.LOST_UP_ACK
                            RootTouchKind.CANCEL -> false
                        }
                        val accepted = kind != RootTouchKind.CANCEL || fault != Fault.UNCONFIRMED_CANCEL
                        when (kind) {
                            RootTouchKind.DOWN -> {
                                if (id in active || active.values.any { !RootInputConstraints.permitsOverlap(target, requireNotNull(it.target)) }) {
                                    throw AssertionError("Backend saw an invalid DOWN on $target with ${active.values}")
                                }
                                active[id] = stroke
                                peakActive = maxOf(peakActive, active.size)
                            }
                            RootTouchKind.UP -> if (active.remove(id) != stroke) throw AssertionError("Backend saw a duplicate UP")
                            RootTouchKind.CANCEL -> if (accepted) active.clear()
                        }
                        clock += dispatchCostMs
                        dispatched++
                        if (trace != null) {
                            val pointer = stepIndex * 3 + id
                            val event = stepIndex * 8 + when (kind) {
                                RootTouchKind.DOWN -> 2 * id
                                RootTouchKind.UP -> 2 * id + 1
                                RootTouchKind.CANCEL -> 6
                            }
                            val planned = when (kind) {
                                RootTouchKind.DOWN -> step.firstDownAtMs + stroke.startMs
                                RootTouchKind.UP -> step.firstDownAtMs + stroke.endMs
                                RootTouchKind.CANCEL -> ""
                            }
                            val dependency = when (kind) {
                                RootTouchKind.DOWN -> stroke.afterReleaseOf?.let { stepIndex * 8 + 2 * it + 1 }
                                RootTouchKind.UP -> event - 1
                                RootTouchKind.CANCEL -> null
                            }
                            val result = if (accepted && !lost) "CONFIRMED" else "UNKNOWN"
                            val release = if (kind == RootTouchKind.DOWN) "DUE" else result
                            trace.appendLine("$sessionId,$event,$pointer,${step.sourceIndex},$target,$kind,$planned,$ready,$at,${clock.takeIf { accepted && !lost } ?: ""},${dependency ?: ""},$result,$release,PASS")
                        }
                        if (lost) {
                            injectedFault = true
                            throw RootTransportInterrupted()
                        }
                        accepted
                    }
                },
            )
            return Result(outcome, clock, dispatched, peakActive, active.size)
        } finally {
            trace?.close()
        }
    }
}
