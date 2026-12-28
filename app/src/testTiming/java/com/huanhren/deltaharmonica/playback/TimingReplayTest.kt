package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.input.*
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional local receipt replay. Only reads the successful rounds, never opens ADB or any audio. */
class TimingReplayTest {
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
    private val points = layout.targets.mapIndexed { i, t -> t.id to ScreenPoint(50f * i, 100f) }.toMap()

    @Test fun replayBothSuccessesThroughPlannerWireAndVirtualDispatcher() {
        val lab = System.getenv("DH_TIMING_LAB")?.let(::File)
        assumeTrue("Set DH_TIMING_LAB to the local receipt directory", lab != null)
        val out = System.getenv("DH_TIMING_RESULTS")?.let(::File)?.apply { mkdirs() }
        for ((name, count) in listOf("boyRound2" to 193, "rainLab" to 375)) {
            val lines = requireNotNull(lab).resolve("$name.csv").readLines().filterNot { it.startsWith('#') }
            val fields = lines.first().split(',')
            val rows = lines.drop(1).map { fields.zip(it.split(',')).toMap() }
            assertEquals(count, rows.size)
            val profile = layout.profile!!
            val notes = rows.map { row ->
                assertEquals("OK", row["status"])
                val region = Region.valueOf(row.getValue("region"))
                val sharp = row.getValue("semitone").toBooleanStrict()
                val key = row.getValue("key")
                val pitch = profile.pitches.getValue(region)[key.removePrefix("NOTE_").toInt() - 1]
                ScriptEvent(row.getValue("scoreMs").toLong(), row.getValue("scoreHoldMs").toLong(),
                    pitch + if (sharp) 1 else 0, key, region, sharp)
            }
            val source = PerformanceScript(2, profile.id, ScriptConverter.fingerprint(profile, layout),
                name, 0, MonophonyPolicy.HIGHEST_NOTE, false, notes,
                provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
            val baseline = PerformanceSettings(1.0, Region.NATURAL, false, root = true, optimized = false)
            val old = baseline.plan(source, layout, 0, count)
            val settings = baseline.copy(optimized = true)
            val plan = settings.plan(source, layout, 0, count)
            val preview = requireNotNull(PreviewScore.performance(source, layout, settings))
            val steps = RootSequencePlanner.build(plan, points)
            compareR2(name, plan, out)
            compareR3(name, steps, out)
            val comparison = buildString {
                appendLine("event,scoreHoldMs,oldStartMs,oldHoldMs,receiptHoldMs,newStartMs,newHoldMs,deltaMs,delayMs,oldControls,newControls,changedKey")
                for (i in notes.indices) {
                    val recorded = rows[i]
                    val before = old.events[i]
                    val after = plan.events[i]
                    fun controls(item: PlannedEvent?) = listOf(item?.regionSwitch, item?.semitoneSwitch).count { it == true }
                    val oldHold = before.predictedEndMs - before.predictedStartMs
                    val hold = after.predictedEndMs - after.predictedStartMs
                    assertEquals(notes[i], before.event)
                    assertEquals(recorded.getValue("predictedMs").toLong(), before.predictedStartMs)
                    assertEquals(recorded.getValue("plannedHoldMs").toLong(), oldHold)
                    assertEquals(notes[i].midiNote, after.event.midiNote)
                    assertEquals(i, after.sourceIndex)
                    assertEquals(after.predictedStartMs, steps[i].noteAtMs)
                    assertEquals(after.predictedEndMs, steps[i].releaseAtMs)
                    assertEquals(steps[i].noteAtMs, preview.notes[i].startTimeMs)
                    assertEquals(hold, preview.notes[i].durationMs)
                    val phase = after.predictedStartMs - after.requestedStartMs - plan.rootPreRollMs
                    assertTrue(phase in -64L..72L)
                    if (phase < 0) assertTrue(if (name == "boyRound2") i + 1 in 153..154 else i + 1 == 9)
                    appendLine(listOf(i + 1, notes[i].durationMs, before.predictedStartMs, oldHold, recorded["holdMs"],
                        after.predictedStartMs, hold, hold - oldHold,
                        after.predictedStartMs - plan.rootPreRollMs - after.requestedStartMs,
                        controls(old.events.getOrNull(i + 1)), controls(plan.events.getOrNull(i + 1)),
                        before.event != after.event).joinToString(","))
                }
            }
            out?.resolve("$name-comparison.csv")?.writeText(comparison)
            assertEquals(old.estimatedTotalMs - old.rootPreRollMs, plan.estimatedTotalMs - plan.rootPreRollMs)
            assertTrue(plan.events.sumOf { it.predictedEndMs - it.predictedStartMs } >
                old.events.sumOf { it.predictedEndMs - it.predictedStartMs })
            fun severe(p: PlaybackPlan) = p.events.count { 2 * (it.predictedEndMs - it.predictedStartMs) < it.event.durationMs }
            assertTrue(severe(plan) <= severe(old))
            for (cost in listOf(2L, 4L)) {
                val replay = RootOfflineSimulator.replay(steps, dispatchCostMs = cost,
                    csv = out?.resolve("$name-dispatch-$cost.csv"))
                assertTrue(replay.outcome.completedAll)
                assertEquals(count, replay.outcome.completed)
                assertEquals(1, replay.peakActive)
                assertEquals(0, replay.activeAtEnd)
                assertEquals(plan.estimatedTotalMs + cost * 2, replay.elapsedMs)
            }
        }
    }

    private fun compareR2(name: String, plan: PlaybackPlan, out: File?) {
        val path = System.getenv("DH_R2_LAB")?.let(::File) ?: return
        val track = if (name == "boyRound2") "boyR2" else "rainR2"
        val lines = path.resolve("$track.csv").readLines().filterNot { it.startsWith('#') }
        val fields = lines.first().split(',')
        val rows = lines.drop(1).map { fields.zip(it.split(',')).toMap() }
        assertEquals(plan.events.size, rows.size)
        var prolonged = 0
        var remaining = 0
        var gain = 0L
        val csv = buildString {
            appendLine("event,scoreHoldMs,r2Start,r2Hold,r2Actual,r4Start,r4Hold,shift,gain,belowHalfR2,belowHalfR4")
            for ((i, item) in plan.events.withIndex()) {
                val r = rows[i]
                fun ms(field: String) = r.getValue(field).toLong()
                assertEquals("OK", r["status"])
                assertEquals(i + 1L, ms("event"))
                assertEquals(item.event.startTimeMs, ms("scoreMs"))
                assertEquals(item.event.durationMs, ms("scoreHoldMs"))
                assertEquals(item.event.noteKeyId, r["key"])
                assertEquals(item.event.pitchRegion.name, r["region"])
                assertEquals(item.event.semitoneEnabled, r.getValue("semitone").toBooleanStrict())
                val hold = item.predictedEndMs - item.predictedStartMs
                val shift = item.predictedStartMs - ms("predictedMs")
                val extra = hold - ms("plannedHoldMs")
                val short = 2 * ms("holdMs") < ms("scoreHoldMs")
                val stillShort = 2 * hold < ms("scoreHoldMs")
                val balanced = if (track == "boyR2") i + 1 in 153..156 else i + 1 in 9..12
                if (!balanced) assertTrue(shift in 0L..32L)
                else assertTrue(shift in -64L..72L)
                assertTrue(item.predictedStartMs - plan.rootPreRollMs - item.requestedStartMs <= 72L)
                if (i == 0 || i == rows.lastIndex) assertEquals(0L, shift)
                if (short) {
                    assertTrue("$track position ${i + 1} unchanged", extra > 0)
                    prolonged++
                } else assertFalse("new short position ${i + 1}", stillShort)
                if (stillShort) remaining++
                gain += extra
                appendLine(listOf(i + 1, ms("scoreHoldMs"), ms("predictedMs"), ms("plannedHoldMs"), ms("holdMs"),
                    item.predictedStartMs, hold, shift, extra, short, stillShort).joinToString(","))
            }
        }
        out?.resolve("$track-recovery.csv")?.writeText(csv)
        assertEquals(if (track == "boyR2") 26 else 23, prolonged)
        assertEquals(0, remaining)
        assertTrue(gain >= 0L)
    }

    // The device logged note DOWN/UP, not each control. Derive the extra wait needed
    // above the earliest legal dispatch, then replay it with two placements of that delay.
    private fun compareR3(name: String, steps: List<RootSequenceStep>, out: File?) {
        val path = System.getenv("DH_R3_LAB")?.let(::File) ?: return
        val track = if (name == "boyRound2") "boyR3" else "rainR3"
        val lines = path.resolve("$track.csv").readLines().filterNot { it.startsWith('#') }
        val keys = lines.first().split(',')
        val rows = lines.drop(1).map { keys.zip(it.split(',')).toMap() }
        assertEquals(steps.size, rows.size)
        fun ms(i: Int, key: String) = rows[i].getValue(key).toLong()
        val prior = steps.mapIndexed { i, step ->
            val last = step.strokes.last().copy(durationMs = ms(i, "plannedHoldMs"))
            assertEquals(rows[i]["key"], last.target?.name)
            step.copy(noteAtMs = ms(i, "predictedMs"), strokes = step.strokes.dropLast(1) + last,
                recoverableHoldMs = 0)
        }
        val waits = LongArray(steps.size)
        val over = LongArray(steps.size) { ms(it, "holdMs") - ms(it, "plannedHoldMs") }
        fun replay(plan: List<RootSequenceStep>, measure: Boolean, inside: Boolean): List<Long> {
            val actual = ArrayList<Long>()
            var clock = 0L
            var controlWait = 0L
            val result = RootSequenceTimeline.play(plan, { clock }, { deadline ->
                val i = actual.size
                val firstReady = maxOf(clock, deadline)
                val controls = plan[i].strokes.lastIndex
                controlWait = if (inside && controls > 0) waits[i] else 0L
                clock = firstReady + waits[i] - controlWait
                0L
            }, { error("use timed gesture") }, { _, receipt ->
                assertTrue(receipt.completed)
                actual.add(requireNotNull(receipt.noteDown))
            }, playTimedGesture = { step, start ->
                val i = actual.size
                val lead = step.strokes.last().startMs
                if (measure) {
                    val observed = ms(i, "predictedMs") + ms(i, "lateMs")
                    if (observed > start + lead) {
                        waits[i] = observed - (clock + 80L * step.strokes.lastIndex)
                        assertTrue("earliest dispatch $track event ${i + 1}", waits[i] >= 0)
                        clock += waits[i]
                    }
                }
                var beforeFirst = true
                RootTouchTimeline.play(step.strokes, { clock }, { deadline ->
                    clock = maxOf(clock, deadline)
                    if (beforeFirst) {
                        clock += controlWait
                        controlWait = 0
                    }
                }, scheduledStartMs = start, settlingSlackMs = step.dispatchMarginMs,
                    maxDownLatenessMs = step.maxLatenessMs + ROOT_RECOVERY_WINDOW_MS
                ) { kind, id, pointers, _, _ ->
                    assertEquals(1, pointers.size)
                    if (kind == RootTouchKind.DOWN) {
                        beforeFirst = false
                        if (id == step.strokes.lastIndex) clock += over[i]
                    }
                    true
                }
            }, onScheduledNote = { i, receipt, planned ->
                val down = requireNotNull(receipt.noteDown)
                val held = requireNotNull(receipt.noteUp) - down
                val programmed = plan[i].strokes.last().durationMs
                assertTrue(held >= programmed - plan[i].reclaim(down - planned, plan.getOrNull(i + 1)))
                if (plan === prior) {
                    assertEquals(ms(i, "lateMs"), down - planned)
                    assertEquals(ms(i, "holdMs"), held)
                } else assertTrue(held * 2 >= ms(i, "scoreHoldMs"))
            })
            assertEquals(RootSequenceOutcome("OK", plan.size), result)
            return actual.mapIndexed { i, down -> down - plan[i].noteAtMs }
        }
        val reference = replay(prior, true, false)
        assertEquals(reference, replay(prior, false, false))
        assertEquals(reference, replay(prior, false, true))
        val boundary = replay(steps, false, false)
        val within = replay(steps, false, true)
        out?.resolve("$track-lag.csv")?.writeText(buildString {
            appendLine("event,waitMs,overHoldMs,r3LateMs,r4BoundaryMs,r4InsideMs")
            for (i in steps.indices) appendLine(listOf(i + 1, waits[i], over[i], reference[i],
                boundary[i], within[i]).joinToString(","))
        })
        for (lag in listOf(boundary, within)) {
            assertEquals(0L, lag.last())
            if (track == "boyR3") {
                assertEquals(17, reference.count { it >= 100 })
                assertTrue(lag.count { it >= 100 } < 3)
                assertTrue(lag.subList(30, 42).max() < 40)
            }
        }
    }
}
