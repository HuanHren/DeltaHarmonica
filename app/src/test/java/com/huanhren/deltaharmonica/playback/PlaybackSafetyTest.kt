package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.message.MessageCode
import com.huanhren.deltaharmonica.message.Notice
import com.huanhren.deltaharmonica.input.TapResult
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.PerformanceScript
import com.huanhren.deltaharmonica.midi.ScriptConverter
import com.huanhren.deltaharmonica.midi.ScriptEvent
import com.huanhren.deltaharmonica.midi.ScriptProvenance
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.model.ReferenceDisplay
import com.huanhren.deltaharmonica.model.Region
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSafetyTest {
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
    private val profile = requireNotNull(layout.profile)
    private val script = PerformanceScript(
        2, profile.id, ScriptConverter.fingerprint(profile, layout), "controls", 0,
        MonophonyPolicy.HIGHEST_NOTE, false, listOf(
            ScriptEvent(0, 100, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(250, 100, 51, "NOTE_2", Region.LOW, true),
        ), provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0),
    )

    @Test fun doubleSwitchInMiddleReplansTheEntireSelectionAndWaitsForRelease() = runTest {
        val safe = PlaybackPlanner.planForPerformance(script, layout, Region.NATURAL, false, 0, 2, 1.25,
            combined = true, minimumTouchMs = 90, combinedLeadMs = 20, gestureOverheadMs = 12)
        val separate = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 2, 1.25,
            combined = false, minimumTouchMs = 90, combinedLeadMs = 20, gestureOverheadMs = 12)
        assertTrue(safe.fatalErrors.toString(), safe.isPlayableSelection(2))
        assertFalse(safe.combined)
        assertEquals(separate.copy(notices = listOf(Notice(MessageCode.PLAN_SPLIT)) + separate.notices),
            safe.copy(warnings = separate.warnings))
        assertTrue(safe.warnings.containsAll(separate.warnings))
        assertTrue(safe.warnings.any { it.contains("分离") })
        val calls = mutableListOf<String>()
        val result = PlaybackRunner { testScheduler.currentTime }.run(safe, {}, {}, { true },
            { id, duration ->
                calls += id
                kotlinx.coroutines.delay(duration)
                TapResult.Completed
            }, {}, dryRunCompleted = true, warningsConfirmed = true)
        assertEquals(listOf("NOTE_2", "REGION_LOW", "SEMITONE_TOGGLE", "NOTE_2"), calls)
        assertEquals(2, result.completed)
        assertNull(result.failure)
    }

    @Test fun oneSwitchAndRootTimelinesKeepOriginalSettingsAndWarnings() {
        val single = PlaybackPlanner.planForPerformance(script, layout, Region.LOW, false, 0, 1, 1.0, combined = true)
        assertTrue(single.combined)
        assertEquals(PlaybackPlanner.plan(script, layout, Region.LOW, false, 0, 1, 1.0, combined = true), single)
        val root = RootPlaybackTiming()
        assertEquals(PlaybackPlanner.plan(script, layout, Region.LOW, true, 0, 2, 1.0, rootTiming = root),
            PlaybackPlanner.planForPerformance(script, layout, Region.LOW, true, 0, 2, 1.0, rootTiming = root))
    }

    @Test fun serialReplanningCannotBypassARejectedCalibration() {
        val region = layout.targets.single { it.id == "REGION_LOW" }
        val invalid = layout.copy(targets = layout.targets.map {
            if (it.id == "SEMITONE_TOGGLE") it.copy(position = region.position) else it
        })
        for (combined in listOf(false, true)) {
            val plan = PlaybackPlanner.planForPerformance(script, invalid, Region.NATURAL, false, 0, 2, 1.0,
                combined = combined)
            assertTrue(plan.fatalErrors.any { it.contains("重合") })
            assertFalse(plan.isPlayableSelection(2))
        }
    }

    @Test fun rawDoubleSwitchPlanCannotReachDispatchEvenIfSuppliedDirectly() = runTest {
        val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 2, 1.0, combined = true)
        assertTrue(plan.fatalErrors.isEmpty())
        assertFalse(plan.isPlayableSelection(2))
        var calls = 0
        val result = PlaybackRunner { testScheduler.currentTime }.run(plan, {}, {}, { true },
            { _, _ -> calls++; TapResult.Completed }, {}, dryRunCompleted = true, warningsConfirmed = true,
            dispatchCombined = { _, _ -> calls++; TapResult.Completed })
        assertNotNull(result.failure)
        assertEquals(0, result.completed)
        assertEquals(0, calls)
    }

    @Test fun stoppingOrLosingFocusInsideEventAndPhaseCallbacksPreventsInput() = runTest {
        for (combined in listOf(false, true)) for (atEvent in listOf(false, true)) for (stop in listOf(false, true)) {
            val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 1, 1.0, combined = combined)
            val runner = PlaybackRunner { testScheduler.currentTime }
            var valid = true
            var calls = 0
            var restores = 0
            fun interrupt() { if (stop) runner.requestStop() else valid = false }
            val result = runner.run(plan, {}, {}, { valid }, { _, _ -> calls++; TapResult.Completed }, { restores++ },
                onPhase = { if (!atEvent && it == PlaybackPhase.WAITING_FOR_GESTURE) interrupt() },
                onEvent = { _, _, finished -> if (atEvent && !finished) interrupt() },
                dispatchCombined = { _, _ -> calls++; TapResult.Completed },
                dryRunCompleted = true, warningsConfirmed = true)
            assertEquals(0, calls)
            assertEquals(0, result.completed)
            assertEquals(1, restores)
            assertEquals(stop, result.stopped)
            assertEquals(!stop, result.failure != null)
        }
    }

    @Test fun stopInRunningCallbackPreventsContinuousStartup() = runTest {
        val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 1, 1.0, rootTiming = RootPlaybackTiming())
        val runner = PlaybackRunner { testScheduler.currentTime }
        var calls = 0
        var restores = 0
        val result = runner.run(plan, {}, {}, { true }, { _, _ -> error("continuous only") }, { restores++ },
            onPhase = { if (it == PlaybackPhase.RUNNING) runner.requestStop() },
            dispatchContinuous = { _, _, _, _ -> calls++; ContinuousPlaybackResult(0, TapResult.Cancelled) },
            dryRunCompleted = true, warningsConfirmed = true)
        assertTrue(result.stopped)
        assertNull(result.failure)
        assertEquals(0, calls)
        assertEquals(1, restores)
    }

    @Test fun cancellationDuringGestureNotificationStillRestoresWithoutDispatch() = runTest {
        for (combined in listOf(false, true)) {
            val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 1, 1.0, combined = combined)
            var calls = 0
            var restores = 0
            val job = launch {
                PlaybackRunner { testScheduler.currentTime }.run(plan, {}, {}, { true },
                    { _, _ -> calls++; TapResult.Completed }, { restores++ },
                    onPhase = { if (it == PlaybackPhase.WAITING_FOR_GESTURE) cancel() },
                    dispatchCombined = { _, _ -> calls++; TapResult.Completed },
                    dryRunCompleted = true, warningsConfirmed = true)
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(0, calls)
            assertEquals(1, restores)
        }
    }

    @Test fun staleNotesCannotTriggerRemainingControlsAfterAStall() = runTest {
        val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 2, 1.0)
        for (after in listOf("NOTE_2", "REGION_LOW")) {
            var stalled = 0L
            val calls = mutableListOf<String>()
            val result = PlaybackRunner { testScheduler.currentTime + stalled }.run(plan, {}, {}, { true },
                { id, _ ->
                    calls += id
                    if (id == after) stalled = 4_000
                    TapResult.Completed
                }, {}, dryRunCompleted = true, warningsConfirmed = true)
            assertEquals(if (after == "NOTE_2") listOf("NOTE_2") else listOf("NOTE_2", "REGION_LOW"), calls)
            assertEquals(1, result.completed)
            assertTrue(result.maxLatenessMs > 2_000L)
            assertTrue(result.failure.orEmpty().contains("2000"))
        }
    }
}
