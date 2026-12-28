package com.huanhren.deltaharmonica.input

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import org.junit.Assert.*
import org.junit.Test

class RootLagRecoveryTest {
    private fun steps(optimized: Boolean, withRest: Boolean = false): List<RootSequenceStep> {
        val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
        val profile = layout.profile!!
        val events = List(7) { i ->
            val pitch = if (i % 2 == 0) 60 else 62
            val start = if (i == 0) 0L else 120L + (i - 1) * 500L + if (withRest && i >= 2) 150 else 0
            ScriptEvent(start, if (i == 0) 120 else 500, pitch, "NOTE_${1 + i % 2}", Region.NATURAL, false)
        }
        val script = PerformanceScript(2, profile.id, ScriptConverter.fingerprint(profile, layout),
            "lag", 0, MonophonyPolicy.HIGHEST_NOTE, false, events,
            provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
        val plan = PerformanceSettings(1.0, Region.NATURAL, false, true, optimized)
            .plan(script, layout, 0, events.size)
        val points = layout.targets.mapIndexed { i, t -> t.id to ScreenPoint(i * 50f, 100f) }.toMap()
        val upload = RootSequenceUpload(events.size, requireTyped = true)
        val steps = RootSequencePlanner.build(plan, points)
        assertTrue(upload.append(0, steps.joinToString("~", transform = RootSequenceProtocol::encode)))
        return requireNotNull(upload.commit())
    }

    private fun replay(steps: List<RootSequenceStep>, lag: Long, pause: Long = 0): List<RootTouchOutcome> {
        var clock = 0L
        var pendingPause = pause
        val receipts = mutableListOf<RootTouchOutcome>()
        val result = RootSequenceTimeline.play(steps, { clock }, { deadline ->
            clock = maxOf(clock, deadline)
            if (receipts.isEmpty()) clock += lag
            if (receipts.size == 1 && pendingPause > 0) {
                clock += pendingPause
                pendingPause.also { pendingPause = 0 }
            } else 0L
        }, { error("expected timed gesture") }, { _, receipt -> receipts += receipt },
            playTimedGesture = { step, start ->
                RootTouchTimeline.play(step.strokes, { clock }, { clock = maxOf(clock, it) },
                    scheduledStartMs = start, settlingSlackMs = step.dispatchMarginMs) { _, _, _, _, _ ->
                    clock += 2
                    true
                }
            })
        assertEquals(RootSequenceOutcome("OK", steps.size), result)
        return receipts
    }

    @Test fun sustainedNotesRecoverAnIsolatedStallWithoutCuttingShortKeysOrBursting() {
        val plan = steps(true)
        val actual = replay(plan, 108)
        assertEquals(96L, actual.first().noteUp!! - actual.first().noteDown!!)
        assertTrue("lag persisted ${actual.mapIndexed { i, r -> r.noteDown!! - plan[i].noteAtMs }}",
            actual[4].noteDown!! - plan[4].noteAtMs <= 12)
        assertEquals(plan.last().noteAtMs, actual.last().noteDown)
        for (i in plan.indices) {
            val down = actual[i].noteDown!!
            val up = actual[i].noteUp!!
            assertTrue(down >= plan[i].noteAtMs)
            assertTrue((up - down) * 10 >= 9 * plan[i].strokes.last().durationMs)
            if (i > 0) assertTrue(down >= actual[i - 1].noteUp!! + 2 + plan[i].minGapMs)
        }
    }

    @Test fun noBorrowingFromPausesRestsOrLegacyMode() {
        for (plan in listOf(steps(false), steps(true, true))) {
            val actual = replay(plan, 90, 350)
            for (i in plan.indices) {
                assertEquals(plan[i].strokes.last().durationMs + 2, actual[i].noteUp!! - actual[i].noteDown!!)
            }
        }
        val normal = steps(true)
        val paused = replay(normal, 0, 450)
        for (i in 1..normal.lastIndex) {
            assertEquals(normal[i].noteAtMs + 450, paused[i].noteDown)
            assertEquals(normal[i].releaseAtMs + 452, paused[i].noteUp)
        }
    }

    @Test fun transportSlackConsumedDuringSwitchIsNotAnExcuseToCutTheSustain() {
        val first = RootSequenceStep(88, listOf(
            RootStroke(1f, 2f, 0, 44, RootInputTarget.LOW),
            RootStroke(3f, 4f, 88, 300, RootInputTarget.NOTE_2, 0)
        ), sourceIndex = 0, dispatchMarginMs = 8, recoverableHoldMs = 30)
        val second = RootSequenceStep(414, listOf(RootStroke(4f, 5f, 0, 90, RootInputTarget.NOTE_3)),
            minGapMs = 18, sourceIndex = 1, dispatchMarginMs = 8)
        var clock = 0L
        val notes = mutableListOf<RootTouchOutcome>()
        val result = RootSequenceTimeline.play(listOf(first, second), { clock }, {
            clock = maxOf(clock, it) + if (notes.isEmpty()) 16 else 0
            0L
        }, { error("expected timed gesture") }, { _, receipt -> notes += receipt },
            playTimedGesture = { step, start ->
                RootTouchTimeline.play(step.strokes, { clock }, { clock = maxOf(clock, it) },
                    scheduledStartMs = start, settlingSlackMs = 8) { _, _, _, _, _ -> true }
            })
        assertTrue(result.completedAll)
        assertEquals(96L, notes.first().noteDown)
        assertEquals(396L, notes.first().noteUp)
    }
}
