package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackPlanTest {
    @Test fun everyFivePercentStepScalesNoteEdgesWithoutDrift() {
        val song = script().copy(events = listOf(0L, 751L, 60_001L).map {
            ScriptEvent(it, 250, 62, "NOTE_2", Region.NATURAL, false)
        })
        for (percent in 50..200 step 5) {
            for (timing in listOf(null, RootPlaybackTiming())) {
                val plan = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 3,
                    percent / 100.0, gestureOverheadMs = 0, rootTiming = timing)
                assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
                assertEquals(Math.round(6_000_100.0 / percent), plan.events.last().predictedStartMs)
                assertEquals(Math.round(6_025_100.0 / percent), plan.events.last().predictedEndMs)
            }
        }
        for (speed in listOf(0.45, 2.05, 1.01, Double.NaN)) {
            assertThrows(IllegalArgumentException::class.java) {
                PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 3, speed)
            }
        }
    }

    @Test fun rootRejectsExtremeStretchDuringPreflight() {
        val song = script().copy(events = List(100) { index ->
            ScriptEvent(index.toLong(), 1L, 62, "NOTE_2", Region.NATURAL, false)
        })
        val plan = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 100, 2.0, rootTiming = RootPlaybackTiming())
        assertEquals(100, plan.events.size)
        assertTrue(plan.fatalErrors.any { it.contains("降低倍速") })
    }
    @Test fun rootSchedulesRegionThenSemitoneBeforeFirstNote() {
        val timing = RootPlaybackTiming()
        val plan = PlaybackPlanner.plan(script(), layout, Region.LOW, true, 0, 8, 1.0, rootTiming = timing)
        assertTrue(plan.fatalErrors.isEmpty())
        assertEquals(2 * timing.controlSlotMs, plan.events.first().predictedStartMs)
        assertEquals(1, plan.regionSwitches)
        assertEquals(1, plan.semitoneSwitches)
        assertTrue(plan.events.drop(1).none { it.regionSwitch || it.semitoneSwitch })
    }

    @Test fun rootUsesInitialControlTimeAsPreRollWithoutCompressingTheFirstBeat() {
        val timing = RootPlaybackTiming()
        val song = script().copy(events = listOf(0L, 330L).map {
            ScriptEvent(it, 95L, 62, "NOTE_2", Region.NATURAL, false)
        })
        val plan = PlaybackPlanner.plan(song, layout, Region.LOW, true, 0, 2, 1.0, rootTiming = timing)
        val preRoll = 2 * timing.controlSlotMs
        assertEquals(preRoll, plan.rootPreRollMs)
        assertEquals(listOf(preRoll, preRoll + 330L), plan.events.map { it.predictedStartMs })
        assertEquals(0, plan.shortenedNotes)
    }

    @Test fun rootScalesNoteOffOnTheSameClockAsNoteOn() {
        val song = script().copy(events = listOf(0L to 92L, 201L to 101L, 521L to 101L).map { (start, hold) ->
            ScriptEvent(start, hold, 62, "NOTE_2", Region.NATURAL, false)
        })
        val plan = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 3, 2.0,
            rootTiming = RootPlaybackTiming())

        assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
        assertEquals(listOf(0L, 101L, 261L), plan.events.map { it.predictedStartMs })
        assertEquals(listOf(46L, 151L, 311L), plan.events.map { it.predictedEndMs })
        assertEquals(311L, plan.estimatedTotalMs)
        assertEquals(0, plan.shortenedNotes)
    }

    @Test fun accessibilityQuantizesBothNoteEdgesOnTheScoreClock() {
        val score = script().copy(events = listOf(
            ScriptEvent(0, 201, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(201, 101, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(302, 101, 62, "NOTE_2", Region.NATURAL, false),
        ))
        val plan = PlaybackPlanner.plan(score, layout, Region.NATURAL, false, 0, 3, 2.0, gestureOverheadMs = 0)

        assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
        assertEquals(listOf(0L, 101L, 151L), plan.events.map { it.predictedStartMs })
        assertEquals(listOf(101L, 151L, 202L), plan.events.map { it.predictedEndMs })
        assertEquals(202L, plan.estimatedTotalMs)
    }

    @Test fun rootShortensSustainsToKeepTheBeatButReportsUnavoidableDelay() {
        val timing = RootPlaybackTiming()
        val song = script().copy(events = listOf(0L to 100L, 100L to 50L, 150L to 100L, 500L to 100L).map { (start, hold) ->
            ScriptEvent(start, hold, 62, "NOTE_2", Region.NATURAL, false)
        })
        val plan = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 4, 1.0, rootTiming = timing)
        assertTrue(plan.fatalErrors.joinToString(), plan.fatalErrors.isEmpty())
        assertEquals(0L, plan.events[0].predictedStartMs)
        val gap = timing.plannedGap(sameKey = true, setupMs = 0L)
        assertEquals(100L - gap, plan.events[0].predictedEndMs)
        assertEquals(100L, plan.events[1].predictedStartMs)
        assertEquals(100L + timing.minNoteHoldMs + gap, plan.events[2].predictedStartMs)
        assertEquals(500L, plan.events[3].predictedStartMs)
        assertEquals(2, plan.shortenedNotes)
        assertTrue(plan.warnings.any { it.contains("时间预算不足") })
    }

    @Test fun rootReportsShortnessAfterClippingAndShowsTheConstrainedTransition() {
        val timing = RootPlaybackTiming()
        val song = script().copy(events = listOf(
            ScriptEvent(0, 200, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(200, 20, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(232, 20, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(270, 200, 75, "NOTE_2", Region.HIGH, true),
        ))
        val plan = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 4, 1.0, rootTiming = timing)

        assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
        assertEquals(listOf(62, 62, 62, 75), plan.events.map { it.event.midiNote })
        assertEquals(2, plan.extendedNotes)
        assertEquals(1, plan.shortenedNotes)
        assertEquals(listOf(146L, 45L, 45L, 200L), plan.events.map { it.predictedEndMs - it.predictedStartMs })
        assertEquals(listOf(
            RootTimingConflict(1, 20, 45, RootTimingConflict.Constraint.NOTE_HOLD),
            RootTimingConflict(2, 20, 45, RootTimingConflict.Constraint.NOTE_HOLD),
            RootTimingConflict(2, 32, 99, RootTimingConflict.Constraint.TRANSITION, repeatedKey = true),
            RootTimingConflict(3, 38, 259, RootTimingConflict.Constraint.TRANSITION,
                repeatedKey = true, controlSetupMs = 184),
        ), plan.rootTimingConflicts)
        assertTrue(plan.warnings.toString(), plan.warnings.any { it.contains("3 个音符短于") })
        assertTrue(plan.warnings.toString(), plan.warnings.any {
            it.contains("同键 2") && it.contains("控制切换 1") &&
                it.contains("第 4 个音符") && it.contains("38 ms") && it.contains("259 ms")
        })
    }

    @Test fun rootKeepsMeasuredLowNoteHoldsAfterClippingAndRecoversAtTheNextRest() {
        val song = script().copy(events = listOf(
            ScriptEvent(0, 100, 50, "NOTE_2", Region.LOW, false),
            ScriptEvent(120, 20, 51, "NOTE_2", Region.LOW, true),
            ScriptEvent(160, 20, 53, "NOTE_3", Region.LOW, true),
            ScriptEvent(220, 20, 55, "NOTE_5", Region.LOW, false),
            ScriptEvent(1_500, 20, 62, "NOTE_2", Region.NATURAL, false),
        ))
        val timing = RootPlaybackTiming()
        for (speed in listOf(1.0, 2.0)) {
            val plan = PlaybackPlanner.plan(song, layout, Region.LOW, false, 0, song.events.size, speed, rootTiming = timing)

            assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
            assertEquals(listOf(65L, 65L, 90L, 45L, 45L), plan.events.map { it.predictedEndMs - it.predictedStartMs })
            assertEquals(song.events.map { it.midiNote }, plan.events.map { it.event.midiNote })
            val nextAfterFirst = plan.rootTimingConflicts.singleOrNull {
                it.sourceIndex == 1 && it.constraint == RootTimingConflict.Constraint.TRANSITION
            }
            assertEquals(65L + timing.controlSlotMs + timing.plannedGap(true, timing.controlSlotMs), nextAfterFirst?.requiredMs)
            assertEquals(plan.events.last().requestedStartMs, plan.events.last().predictedStartMs)
        }
    }

    @Test fun rootKeepsTheConfiguredHigherMinimumForTheMeasuredLowPitches() {
        val event = ScriptEvent(0, 20, 53, "NOTE_4", Region.LOW, false)
        val plan = PlaybackPlanner.plan(script().copy(events = listOf(event)), layout, Region.LOW, false, 0, 1, 1.0,
            rootTiming = RootPlaybackTiming(minNoteHoldMs = 120))

        assertTrue(plan.fatalErrors.toString(), plan.fatalErrors.isEmpty())
        assertEquals(120L, plan.events.single().predictedEndMs - plan.events.single().predictedStartMs)
        assertEquals(120L, plan.rootTimingConflicts.single().requiredMs)
    }

    @Test fun skipSemitoneKeepsExactNaturalFingeringsAndOriginalScoreTime() {
        val song = script().copy(events = listOf(
            ScriptEvent(0, 70, 63, "NOTE_2", Region.NATURAL, true),
            ScriptEvent(300, 90, 53, "NOTE_3", Region.LOW, true),
            ScriptEvent(600, 70, 63, "NOTE_2", Region.NATURAL, true),
            ScriptEvent(900, 90, 62, "NOTE_2", Region.NATURAL, false),
        ))
        for (timing in listOf(null, RootPlaybackTiming())) {
            val filtered = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 4, 2.0,
                rootTiming = timing, skipSemitone = true)
            val original = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 4, 2.0, rootTiming = timing)

            assertTrue(filtered.fatalErrors.toString(), filtered.fatalErrors.isEmpty())
            assertEquals(listOf(0, 1, 2, 3), filtered.events.map { it.sourceIndex })
            assertEquals(listOf(0L, 150L, 300L, 450L), filtered.events.map { it.requestedStartMs })
            assertEquals(listOf(62, 53, 62, 62), filtered.events.map { it.event.midiNote })
            assertEquals(listOf("NOTE_2", "NOTE_4", "NOTE_2", "NOTE_2"), filtered.events.map { it.event.noteKeyId })
            assertEquals(song.events.map { it.durationMs }, filtered.events.map { it.event.durationMs })
            assertEquals(listOf(63, 53, 63, 62), original.events.map { it.event.midiNote })
            assertTrue(filtered.events.none { it.semitoneSwitch || it.event.semitoneEnabled })
            assertEquals(0, filtered.semitoneSwitches)
            assertEquals(2, filtered.adjustedSemitoneNotes)
            assertEquals(4, original.events.size)
            assertTrue(original.semitoneSwitches > 0)
        }
    }

    @Test fun skipSemitoneRequiresAClosedGameToggleAndKeepsAnAllChromaticSelection() {
        val song = script().copy(events = listOf(
            ScriptEvent(0, 60, 63, "NOTE_2", Region.NATURAL, true),
            ScriptEvent(300, 60, 62, "NOTE_2", Region.NATURAL, false),
        ))
        val single = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 1, 1.0, skipSemitone = true)
        val toggleOn = PlaybackPlanner.plan(song, layout, Region.NATURAL, true, 1, 1, 1.0, skipSemitone = true)

        assertTrue(single.isPlayableSelection(1))
        assertEquals(1, single.adjustedSemitoneNotes)
        assertEquals(62, single.events.single().event.midiNote)
        assertFalse(single.events.single().event.semitoneEnabled)
        assertFalse(toggleOn.isPlayableSelection(1))
        assertTrue(toggleOn.fatalErrors.any { it.contains("关闭半音") })
        assertEquals(0, toggleOn.semitoneSwitches)
    }

    @Test fun skipSemitonePlanCanArmWithItsOriginalSourceCount() {
        val song = script().copy(events = listOf(
            ScriptEvent(0, 60, 62, "NOTE_2", Region.NATURAL, false),
            ScriptEvent(300, 60, 63, "NOTE_2", Region.NATURAL, true),
            ScriptEvent(600, 60, 65, "NOTE_4", Region.NATURAL, false),
        ))
        val filtered = PlaybackPlanner.plan(song, layout, Region.NATURAL, false, 0, 3, 1.0,
            rootTiming = RootPlaybackTiming(), skipSemitone = true)

        assertEquals(3, filtered.events.size)
        assertEquals(1, filtered.adjustedSemitoneNotes)
        assertTrue(filtered.isPlayableSelection(song.events.size))
        assertFalse(filtered.isPlayableSelection(song.events.size - 1))
        assertFalse(filtered.copy(events = filtered.events.dropLast(1)).isPlayableSelection(song.events.size))
        assertFalse(filtered.copy(adjustedSemitoneNotes = 4).isPlayableSelection(song.events.size))
        assertFalse(filtered.copy(skipSemitone = false).isPlayableSelection(song.events.size))
        assertFalse(filtered.copy(fatalErrors = listOf("Invalid plan")).isPlayableSelection(song.events.size))
    }
    @Test fun gestureOverheadIsBudgetedOnlyWhenTheOriginalTimelineHasNoRoom() {
        val dense = script().copy(events=(0..2).map { ScriptEvent(it*100L,100,62,"NOTE_2",Region.NATURAL,false) })
        val plan=PlaybackPlanner.plan(dense,layout,Region.NATURAL,false,0,3,1.0,gestureOverheadMs=30)
        assertEquals(listOf(0L,130L,260L), plan.events.map { it.predictedStartMs })
        assertTrue(plan.warnings.any { it.contains("30") && it.contains("估算") })
        val spacious=dense.copy(events=dense.events.mapIndexed { i,e -> e.copy(startTimeMs=i*500L) })
        val room=PlaybackPlanner.plan(spacious,layout,Region.NATURAL,false,0,3,1.0,gestureOverheadMs=30)
        assertEquals(listOf(0L,500L,1000L),room.events.map { it.predictedStartMs })
    }

    @Test fun controlGestureOverheadIsIncludedInTheFirstEventBudget() {
        val plan=PlaybackPlanner.plan(script(),layout,Region.LOW,false,0,8,1.0,gestureOverheadMs=30)
        assertEquals(280L,plan.events.first().predictedStartMs)
        assertEquals(100L,plan.events.first().predictedEndMs-plan.events.first().predictedStartMs)
    }
    @Test fun extremeScriptTimeMustNotOverflowIntoPlayablePlan() {
        val original = script()
        val event = original.events.first()
        val extreme = original.copy(events=listOf(event.copy(startTimeMs=0, durationMs=100),
            event.copy(startTimeMs=Long.MAX_VALUE-1000, durationMs=100)))
        val calibrated = layout.copy(referenceDisplay=ReferenceDisplay(2670,1200))
        val plan = PlaybackPlanner.plan(extreme, calibrated, Region.NATURAL, false, 0, 2, .5)
        assertTrue("超大时间必须阻止播放", plan.fatalErrors.isNotEmpty())
        assertTrue("规划时间不能发生负数溢出", plan.events.all { it.predictedStartMs >= 0 && it.predictedEndMs >= it.predictedStartMs })
    }
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670,1200))
    private val profile = layout.profile!!
    private fun script() = PerformanceScript(schemaVersion=2, instrumentProfileId=profile.id,
        profileFingerprint=ScriptConverter.fingerprint(profile,layout), sourceMidiName="test.mid",sourceTrack=0,
        monophonyPolicy=MonophonyPolicy.HIGHEST_NOTE,mappingVerified=false,
        events=(0..7).map { ScriptEvent(it*100L,100L,62,"NOTE_2",Region.NATURAL,false) },
        provenance=ScriptProvenance(importStatus="CLEAN",warnings=emptyList(),discardedMs=0,unmappedCount=0))
    @Test fun planWarnsOfTimingAndAccountsForSwitchesWithoutOverlap() {
        val plan=PlaybackPlanner.plan(script(),layout,Region.LOW,true,0,8,1.0)
        assertTrue(plan.fatalErrors.isEmpty())
        assertEquals(1,plan.regionSwitches); assertEquals(1,plan.semitoneSwitches)
        assertEquals(8,plan.events.size)
        assertTrue(plan.events.zipWithNext().all { (a,b) -> a.predictedEndMs <= b.predictedStartMs })
        assertTrue(plan.warnings.isNotEmpty())
    }
    @Test fun legacyAndUnmappedCannotSilentlyPass() {
        val old = script().copy(schemaVersion=1,provenance=null)
        val plan=PlaybackPlanner.plan(old,layout,Region.NATURAL,false,0,8,1.0)
        assertTrue(plan.warnings.any { it.contains("历史") })
        val invalid=script().copy(provenance=script().provenance!!.copy(unmappedCount=1))
        assertTrue(PlaybackPlanner.plan(invalid,layout,Region.NATURAL,false,0,8,1.0).fatalErrors.isNotEmpty())
    }
    @Test fun rejectsInvalidTargetAndUnsafeDuration() {
        val s=script(); val broken=s.copy(events=s.events.toMutableList().apply { this[0]=this[0].copy(noteKeyId="missing",durationMs=3000) })
        assertTrue(PlaybackPlanner.plan(broken,layout,Region.NATURAL,false,0,8,1.0).fatalErrors.isNotEmpty())
    }
    @Test fun provenanceRoundTripsAndAppearsInDryRun() {
        val s=script().copy(provenance=ScriptProvenance("RECOVERED",listOf("轨道被截断"),101,0))
        val decoded=ScriptCodec.decode(ScriptCodec.encode(s))
        assertEquals(s.provenance,decoded.provenance)
        val plan=PlaybackPlanner.plan(decoded,layout,Region.NATURAL,false,0,8,.75)
        assertTrue(plan.warnings.any { it.contains("轨道被截断") })
        assertTrue(plan.warnings.any { it.contains("101") })
    }
    @Test fun completeSongHasNoSixteenEventLimitAndRetainsEveryEvent() {
        val many=script().copy(events=(0 until 149).map { ScriptEvent(it*300L,100,60,"NOTE_1",Region.NATURAL,false) })
        val plan=PlaybackPlanner.plan(many,layout,Region.NATURAL,false,0,many.events.size,1.0)
        assertEquals(149,plan.events.size)
        assertTrue(plan.fatalErrors.isEmpty())
        assertEquals(148,plan.events.last().sourceIndex)
    }
    @Test fun switchDelayCanBeAbsorbedByRestAndDoesNotGrowAutomatically() {
        val notes=(0 until 8).map { i -> ScriptEvent(if(i==0) 0 else 1000L+i*300,100,62,"NOTE_2",Region.NATURAL,false) }
        val plan=PlaybackPlanner.plan(script().copy(events=notes),layout,Region.LOW,false,0,8,1.0)
        assertEquals(280,plan.events.first().predictedStartMs)
        assertEquals(plan.events[1].requestedStartMs,plan.events[1].predictedStartMs)
        assertEquals(plan.events.last().requestedStartMs,plan.events.last().predictedStartMs)
    }
    @Test fun invalidEventOutsideAuditionStillBlocksPlayback() {
        val many=script().copy(events=(0 until 149).map { ScriptEvent(it*300L,100,60,if(it==148) "missing" else "NOTE_1",Region.NATURAL,false) })
        val plan=PlaybackPlanner.plan(many,layout,Region.NATURAL,false,0,8,1.0)
        assertTrue(plan.fatalErrors.any { it.contains("149") })
        assertEquals(148,PlaybackPlanner.mappedEventCount(many,layout))
    }
    @Test fun doubleSpeedScalesBothStartAndDuration() {
        val plan=PlaybackPlanner.plan(script(),layout,Region.NATURAL,false,0,8,2.0)
        assertEquals(50L,plan.events[1].requestedStartMs)
        assertEquals(50L,plan.events[0].predictedEndMs-plan.events[0].predictedStartMs)
    }
    @Test fun combinedSwitchAddsOnlyGestureLeadAndTracksActualState() {
        val plan=PlaybackPlanner.plan(script(),layout,Region.LOW,true,0,8,1.0,combined=true)
        assertEquals(1,plan.regionSwitches); assertEquals(1,plan.semitoneSwitches)
        assertEquals(40L,plan.events.first().predictedStartMs)
        assertFalse(plan.events[1].regionSwitch); assertFalse(plan.events[1].semitoneSwitch)
        assertEquals(plan.events.last().requestedStartMs+250,plan.events.last().predictedStartMs)
    }
    @Test fun sharedConfirmedStateDrivesFirstSwitchAndUnknownIsRejected() {
        val previous=PlaybackPreparation.runtimeState.value
        try {
            PlaybackPreparation.runtimeState.value=InstrumentRuntimeState().confirmRegion(Region.LOW).confirmSemitone(true)
            val shared=PlaybackPreparation.runtimeState.value
            assertEquals(SyncStatus.USER_CONFIRMED,shared.syncStatus)
            val plan=PlaybackPlanner.plan(script(),layout,shared.pitchRegion,shared.semitoneEnabled,0,8,1.0,combined=true)
            assertTrue(plan.events.first().regionSwitch); assertTrue(plan.events.first().semitoneSwitch)
            val unknown=PlaybackPlanner.plan(script(),layout,null,null,0,8,1.0,combined=true)
            assertTrue(unknown.fatalErrors.any { it.contains("确认") })
        } finally { PlaybackPreparation.runtimeState.value=previous }
    }
    @Test fun shortNotesAreExtendedAndCountedWithoutOverlapping() {
        val song=script().copy(events=(0 until 8).map { ScriptEvent(it*100L,50,60,"NOTE_1",Region.NATURAL,false) })
        val plan=PlaybackPlanner.plan(song,layout,Region.NATURAL,false,0,8,1.0,minimumTouchMs=150)
        assertEquals(8,plan.extendedNotes)
        assertTrue(plan.events.all { it.predictedEndMs-it.predictedStartMs == 150L })
        assertTrue(plan.events.zipWithNext().all { (a,b) -> a.predictedEndMs <= b.predictedStartMs })
        assertTrue(plan.warnings.any { it.contains("8") && it.contains("最短") })
    }
    @Test fun speedScalesNoteStartAndDurationInBothDirections() {
        val slow=PlaybackPlanner.plan(script(),layout,Region.NATURAL,false,0,8,.5)
        val fast=PlaybackPlanner.plan(script(),layout,Region.NATURAL,false,0,8,2.0)
        assertEquals(200L,slow.events[1].requestedStartMs)
        assertEquals(200L,slow.events[0].predictedEndMs-slow.events[0].predictedStartMs)
        assertEquals(50L,fast.events[1].requestedStartMs)
        assertEquals(50L,fast.events[0].predictedEndMs-fast.events[0].predictedStartMs)
    }
    @Test fun waitingShowsSelectedEventCountInsteadOfZero() {
        val plan=PlaybackPlanner.plan(script(),layout,Region.NATURAL,false,0,8,1.0)
        val state=PlaybackProgress.waitingForGame(plan)
        assertEquals(8,state.total); assertEquals(0,state.completed); assertEquals(PlaybackStatus.WAITING_FOR_GAME,state.phase)
        val song=script().copy(events=(0 until 149).map { ScriptEvent(it*300L,100,60,"NOTE_1",Region.NATURAL,false) })
        val full=PlaybackPlanner.plan(song,layout,Region.NATURAL,false,0,149,1.0)
        assertEquals(149,PlaybackProgress.waitingForGame(full).total)
        try { PlaybackProgress.waitingForGame(full.copy(events=emptyList())); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun playbackOptimizesAmbiguousPitchFromConfirmedCurrentState() {
        val song=script().copy(events=(0 until 8).map { ScriptEvent(it*300L,100,72,"NOTE_8",Region.NATURAL,false) })
        val plan=PlaybackPlanner.plan(song,layout,Region.HIGH,false,0,8,1.0)
        assertTrue(plan.fatalErrors.isEmpty())
        assertEquals(0,plan.regionSwitches)
        assertTrue(plan.events.all { it.event.noteKeyId=="NOTE_1" && it.event.pitchRegion==Region.HIGH && it.event.midiNote==72 })
    }
    @Test fun unknownRegionCanBeSelectedButUnknownSemitoneIsRejected() {
        val knownSemi=PlaybackPlanner.plan(script(),layout,null,false,0,8,1.0)
        assertTrue(knownSemi.fatalErrors.isEmpty()); assertTrue(knownSemi.events.first().regionSwitch)
        assertTrue(PlaybackPlanner.plan(script(),layout,null,null,0,8,1.0).fatalErrors.isNotEmpty())
    }
}
