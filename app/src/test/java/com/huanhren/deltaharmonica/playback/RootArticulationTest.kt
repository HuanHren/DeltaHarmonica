package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.input.*
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import org.junit.Assert.*
import org.junit.Test

class RootArticulationTest {
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670,1200))
    private val points = layout.targets.mapIndexed { i, t -> t.id to ScreenPoint(i * 50f, 100f) }.toMap()
    private val timing = RootPlaybackTiming(optimized = true)
    private fun plan(vararg notes: ScriptEvent) = PlaybackPlanner.planForPerformance(
        PerformanceScript(2, layout.profile!!.id, ScriptConverter.fingerprint(layout.profile, layout),
            "test", 0, MonophonyPolicy.HIGHEST_NOTE, false, notes.toList(),
            provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0)),
        layout, Region.NATURAL, false, 0, notes.size, 1.0, rootTiming = timing)

    @Test fun doubleChangePreservesMoreOfPreviousNoteAndStillWaitsAfterEachConfirmedUp() {
        val plan = plan(ScriptEvent(0, 265, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(265, 200, 75, "NOTE_2", Region.HIGH, true))
        val steps = RootSequencePlanner.build(plan, points)
        assertEquals(63L, steps.first().releaseAtMs)
        assertEquals(265L, steps.last().noteAtMs)
        val step = RootSequenceProtocol.decodeChunk(RootSequenceProtocol.encode(steps.last()))!!.single()
        assertEquals(listOf(RootInputTarget.HIGH, RootInputTarget.SEMITONE, RootInputTarget.NOTE_2),
            step.strokes.map { it.target })
        assertEquals(18L, step.minGapMs)
        var clock = step.firstDownAtMs
        val dispatch = mutableListOf<Long>()
        val result = RootTouchTimeline.play(step.strokes, { clock }, { clock = maxOf(clock, it) },
            scheduledStartMs = clock, settlingSlackMs = step.dispatchMarginMs) { _, _, _, _, time ->
            dispatch.add(time)
            clock += 6
            true
        }
        assertTrue(result.completed)
        assertEquals(listOf(89L, 139L, 181L, 231L, 273L, 479L), dispatch)
    }

    @Test fun sameKeyRetriggersAndMeasuredFloorsSurviveSchedulingAndUpload() {
        val steps = RootSequencePlanner.build(plan(
            ScriptEvent(0, 200, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(200, 100, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(600, 20, 53, "NOTE_4", Region.LOW, false)), points)
        assertEquals(150L, steps[0].releaseAtMs)
        assertEquals(42L, steps[1].minGapMs)
        assertEquals(300L, steps[1].releaseAtMs)
        assertEquals(690L, steps[2].releaseAtMs)
        val result = RootOfflineSimulator.replay(steps, dispatchCostMs = 4)
        assertEquals(3, result.outcome.completed)
        assertEquals(0, result.activeAtEnd)
        assertEquals(1, result.peakActive)
    }

    @Test fun lostReleaseAndInterruptedControlStillTerminateTheSequence() {
        val steps = RootSequencePlanner.build(plan(
            ScriptEvent(0, 265, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(265, 200, 75, "NOTE_2", Region.HIGH, true)), points)
        for (fault in RootOfflineSimulator.Fault.entries) {
            val result = RootOfflineSimulator.replay(steps, fault = fault, faultStep = 1)
            assertFalse(result.outcome.completedAll)
            assertEquals(1, result.outcome.completed)
            if (fault == RootOfflineSimulator.Fault.UNCONFIRMED_CANCEL) {
                assertEquals("UNCONFIRMED", result.outcome.status)
                assertEquals(1, result.activeAtEnd)
            } else assertEquals(0, result.activeAtEnd)
        }
        val encoded = RootSequenceProtocol.encode(steps.last())
        assertNull(RootSequenceProtocol.decodeChunk(encoded.replace(",8|", ",13|")))
        assertNull(RootSequenceProtocol.decodeChunk(encoded.replace(",8|", ",-1|")))
    }

    @Test fun atEqualTotalLossShiftTheChangeOntoALongerNote() {
        val notes = plan(ScriptEvent(0, 600, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(600, 200, 72, "NOTE_8", Region.NATURAL, false),
            ScriptEvent(800, 200, 74, "NOTE_2", Region.HIGH, false)).events
        assertEquals(listOf(62, 72, 74), notes.map { it.event.midiNote })
        assertEquals(Region.HIGH, notes[1].event.pitchRegion)
        assertEquals(listOf(0L, 600L, 800L), notes.map { it.predictedStartMs })
        assertEquals(listOf(486L, 174L, 200L), notes.map { it.predictedEndMs - it.predictedStartMs })
    }
}
