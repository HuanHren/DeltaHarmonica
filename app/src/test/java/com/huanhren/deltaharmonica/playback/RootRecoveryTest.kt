package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.input.RootOfflineSimulator
import com.huanhren.deltaharmonica.input.RootSequencePlanner
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import org.junit.Assert.*
import org.junit.Test

class RootRecoveryTest {
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
    private val points = layout.targets.mapIndexed { i, t -> t.id to ScreenPoint(i * 50f, 100f) }.toMap()
    private val settings = PerformanceSettings(1.0, Region.NATURAL, false, root = true, optimized = true)
    private fun script(vararg events: ScriptEvent) = PerformanceScript(2, layout.profile!!.id,
        ScriptConverter.fingerprint(layout.profile, layout), "recovery", 0, MonophonyPolicy.HIGHEST_NOTE,
        false, events.toList(), provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
    private fun key(t: Long, ms: Long, sharp: Boolean = false) =
        ScriptEvent(t, ms, if (sharp) 63 else 62, "NOTE_2", Region.NATURAL, sharp)

    @Test fun useRestAfterTheFollowingNoteWithoutShorteningItOrMovingTheLastBeat() {
        val s = script(key(0, 188), key(188, 187, true), key(590, 210, true))
        val plan = settings.plan(s, layout, 0, 3)
        val notes = requireNotNull(PreviewScore.performance(s, layout, settings)).notes
        assertTrue(notes[0].durationMs in 100L..106L)
        assertEquals(114L, notes[1].startTimeMs - notes[0].durationMs)
        assertEquals(187L, notes[1].durationMs)
        assertEquals(590L, notes.last().startTimeMs)
        assertEquals(800L, plan.estimatedTotalMs)
        assertEquals(1, plan.shortenedNotes)
        val steps = RootSequencePlanner.build(plan, points)
        for (i in notes.indices) {
            assertEquals(notes[i].startTimeMs, steps[i].noteAtMs)
            assertEquals(notes[i].startTimeMs + notes[i].durationMs, steps[i].releaseAtMs)
        }
        val fallback = settings.copy(optimized = false).plan(s, layout, 0, 3)
        assertEquals(66L, fallback.events.first().predictedEndMs)
        assertEquals(188L, fallback.events[1].predictedStartMs)
    }

    @Test fun simulationWithAssumedKeysRetainsRecoveryAndBlocksUncalibratedDispatch() {
        val s = script(key(0, 188), key(188, 187, true), key(590, 210, true))
        val local = s.copy(profileFingerprint = ScriptConverter.fingerprint(layout.profile!!))
        val assumed = requireNotNull(PreviewScore.performance(local, null, settings))
        val calibrated = requireNotNull(PreviewScore.performance(s, layout, settings))
        assertEquals(calibrated.notes, assumed.notes)
        assertTrue(assumed.assumedSetup)
        assertFalse(assumed.plan.isPlayableSelection(3))
    }

    @Test fun consecutiveChangesShareOnlyRecoverableTimeAndRespectEveryPhysicalGap() {
        val s = script(key(0, 209), key(209, 209, true), key(418, 209), key(627, 626, true), key(1253, 300))
        val plan = settings.plan(s, layout, 0, 5)
        val steps = RootSequencePlanner.build(plan, points)
        for (i in 0..2) {
            assertTrue(steps[i].releaseAtMs - steps[i].noteAtMs >= 105L)
            assertEquals(114L, steps[i + 1].noteAtMs - steps[i].releaseAtMs)
        }
        assertTrue(steps[3].noteAtMs in 657L..659L)
        assertTrue(steps[3].releaseAtMs - steps[3].noteAtMs >= 480L)
        assertEquals(1253L, steps[4].noteAtMs)
        val replay = RootOfflineSimulator.replay(steps, dispatchCostMs = 4)
        assertEquals(5, replay.outcome.completed)
        assertEquals(0, replay.activeAtEnd)
        assertEquals(1, replay.peakActive)
    }

    @Test fun noRecoveryBeyondSelectionOrByBreakingAnotherShortKey() {
        val s = script(key(0, 188), key(188, 100, true), key(288, 300, true))
        val bounded = settings.plan(s, layout, 0, 2)
        assertEquals(74L, bounded.events[0].predictedEndMs)
        assertEquals(188L, bounded.events[1].predictedStartMs)
        val tight = settings.plan(s, layout, 0, 3)
        assertEquals(74L, tight.events[0].predictedEndMs)
        assertEquals(50L, tight.events[1].predictedEndMs - tight.events[1].predictedStartMs)
        assertEquals(288L, tight.events[2].predictedStartMs)
    }

    @Test fun speedAndSelectionApplyBeforeTestingForAnOverlyShortHold() {
        val s = script(key(0, 500), key(500, 376), key(876, 374, true), key(1450, 400, true))
        val speed = settings.copy(speed = 2.0)
        val preview = requireNotNull(PreviewScore.performance(s, layout, speed, 1, 3))
        assertTrue(preview.notes.first().durationMs >= 94)
        assertEquals(475L, preview.notes.last().startTimeMs)
        assertEquals(675L, preview.duration)
        assertEquals(listOf(1, 2, 3), preview.timeline.map { it.sourceIndex })
        val normal = settings.plan(s, layout, 1, 3)
        assertEquals(376L, normal.events[1].predictedStartMs)
    }

    @Test fun doubleThenSingleSwitchCanShareTimeAcrossBothSidesOfAShortPair() {
        val s = script(key(0, 740, true),
            ScriptEvent(938, 187, 81, "NOTE_6", Region.HIGH, false),
            key(1125, 188, true), key(1313, 187),
            ScriptEvent(1500, 375, 67, "NOTE_5", Region.NATURAL, false),
            ScriptEvent(1875, 375, 69, "NOTE_6", Region.NATURAL, false))
        val plan = settings.plan(s, layout, 0, 6)
        val preview = requireNotNull(PreviewScore.performance(s, layout, settings))
        val steps = RootSequencePlanner.build(plan, points)
        val holds = steps.map { it.releaseAtMs - it.noteAtMs }
        assertTrue("half lengths not restored $holds", holds[1] >= 94 && holds[2] >= 94)
        assertTrue(holds[0] >= 620 && holds[3] >= 113 && holds[4] >= 300)
        assertEquals(202L, steps[2].noteAtMs - steps[1].releaseAtMs)
        assertEquals(114L, steps[3].noteAtMs - steps[2].releaseAtMs)
        assertEquals(88L, steps.first().noteAtMs)
        assertEquals(1963L, steps.last().noteAtMs)
        for ((i, step) in steps.withIndex()) {
            assertTrue(step.noteAtMs - plan.rootPreRollMs - s.events[i].startTimeMs in -64L..72L)
            assertEquals(holds[i], preview.notes[i].durationMs)
            assertEquals(step.noteAtMs, preview.notes[i].startTimeMs)
        }
        assertTrue(plan.warnings.any { "提前" in it })
        val isolated = settings.plan(s, layout, 1, 2)
        assertEquals(isolated.rootPreRollMs, isolated.events.first().predictedStartMs)
        assertTrue(isolated.events.last().predictedStartMs >= 187 + isolated.rootPreRollMs)
    }
}
