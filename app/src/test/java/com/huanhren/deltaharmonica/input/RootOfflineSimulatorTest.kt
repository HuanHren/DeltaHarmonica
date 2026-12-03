package com.huanhren.deltaharmonica.input

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID
import kotlin.random.Random

class RootOfflineSimulatorTest {
    private val octave = listOf(RootInputTarget.LOW, RootInputTarget.NATURAL, RootInputTarget.HIGH)
    private val controls = octave + RootInputTarget.SEMITONE

    @Test fun everyGameControlAllowsEveryNoteAndAllSameChannelPairsConflict() {
        val notes = (0..7).map(RootInputTarget::note)
        for (first in notes) for (second in notes) {
            assertFalse(RootInputConstraints.permitsOverlap(first, second))
            assertFalse(RootInputConstraints.accepts(listOf(stroke(first, 0, 45), stroke(second, 1, 45))))
        }
        for (first in controls) for (second in controls) {
            assertFalse(RootInputConstraints.permitsOverlap(first, second))
            val simultaneous = listOf(stroke(first, 0, 45), stroke(second, 1, 45), stroke(notes.first(), 46, 45))
            assertFalse(RootInputConstraints.accepts(simultaneous))
            if (first != second) {
                assertTrue(RootInputConstraints.accepts(simultaneous.toMutableList().apply {
                    this[1] = this[1].copy(startMs = 45, afterReleaseOf = 0)
                    this[2] = this[2].copy(startMs = 90, afterReleaseOf = 1)
                }))
            }
        }
        for (control in controls) for (note in notes) {
            assertTrue(RootInputConstraints.permitsOverlap(note, control))
            val independent = listOf(stroke(control, 0, 44), stroke(note, 15, 45))
            val result = RootOfflineSimulator.replay(listOf(RootSequenceStep(15, independent, sourceIndex = 0)))
            assertEquals(RootSequenceOutcome("OK", 1), result.outcome)
            assertEquals(2, result.peakActive)
            assertEquals(0, result.activeAtEnd)
        }
    }

    @Test fun offlineTimelineFixtureMatrixExportsPlannedDispatchAndConfirmationEvidence() {
        val natural = score(8)
        val octaveSwitching = score(18) { index -> listOf(octave[index % 3]) }
        val semitoneSwitching = score(16) { listOf(RootInputTarget.SEMITONE) }
        val alternating = score(16) { index -> if (index % 2 == 0) octave.take(1) else listOf(RootInputTarget.SEMITONE) }
        val scenarios = mapOf(
            "A-natural" to natural,
            "B-octave-switch" to octaveSwitching,
            "C-semitone-switch" to semitoneSwitching,
            "D-alternating-control" to alternating,
            "E-note-semitone-overlap" to overlapping(RootInputTarget.SEMITONE),
            "F-note-octave-overlap" to overlapping(RootInputTarget.HIGH),
            "G-repeat-key" to score(8, pickKey = { 2 }),
            "H-dense" to score(40, spacing = 69, hold = { 45 }),
            "I-mixed-holds" to score(10, spacing = 700, hold = { if (it % 2 == 0) 617 else 45 }),
            "J-repeated-notes" to score(20, pickKey = { it / 4 % 8 }),
            "K-long-tail" to score(8, hold = { if (it == 7) 60_000 else 45 }),
        )
        for ((name, sequence) in scenarios) {
            val overlap = name.startsWith("E-") || name.startsWith("F-")
            val trace = RootOfflineSimulator.reportCsv(name)
            val replay = RootOfflineSimulator.replay(sequence, csv = trace)
            assertEquals(name, RootSequenceOutcome("OK", sequence.size), replay.outcome)
            assertEquals(name, sequence.sumOf { it.strokes.size * 2 }, replay.dispatches)
            assertEquals(name, if (overlap) 2 else 1, replay.peakActive)
            assertEquals(name, 0, replay.activeAtEnd)
            assertTrue(name, replay.elapsedMs >= sequence.last().releaseAtMs)
            trace?.useLines { lines -> assertEquals(replay.dispatches + 1, lines.count()) }
        }
    }

    @Test fun oneThousandFaultsAndOneThousandFreshSessionsDoNotSharePointersOrProgress() {
        val seed = 0xD311A
        val random = Random(seed)
        val fixture = score(6)
        repeat(1_000) { index ->
            val session = UUID(10, index.toLong()).toString()
            val fault = RootOfflineSimulator.Fault.entries[random.nextInt(RootOfflineSimulator.Fault.entries.size - 1)]
            val faultStep = random.nextInt(fixture.size)
            val disrupted = RootOfflineSimulator.replay(fixture, session, fault = fault, faultStep = faultStep)
            val terminal = if (fault == RootOfflineSimulator.Fault.STOP) "STOPPED" else "TRANSPORT"
            assertEquals("seed=$seed cycle=$index fault=$fault", RootSequenceOutcome(terminal, faultStep), disrupted.outcome)
            assertEquals(0, disrupted.activeAtEnd)
            val recovered = RootOfflineSimulator.replay(fixture, UUID(11, index.toLong()).toString())
            assertEquals(RootSequenceOutcome("OK", fixture.size), recovered.outcome)
            assertEquals(0, recovered.activeAtEnd)
            assertEquals(12, recovered.dispatches)
        }
        val unconfirmed = RootOfflineSimulator.replay(fixture, fault = RootOfflineSimulator.Fault.UNCONFIRMED_CANCEL,
            csv = RootOfflineSimulator.reportCsv("fault-release-unconfirmed"))
        assertEquals(RootSequenceOutcome("UNCONFIRMED", 0), unconfirmed.outcome)
        assertEquals(1, unconfirmed.activeAtEnd)
        assertEquals(2, unconfirmed.dispatches)
    }

    @Test fun tenThousandFaultCyclesRequireReleaseEvidenceBeforeTheReplacementSession() = runTest {
        val seed = 0x25_02_D3
        val random = Random(seed)
        val variants = RootOfflineSimulator.Fault.entries
        val counts = IntArray(variants.size)
        val fixture = score(4, spacing = 350, hold = { 60L }) { index -> listOf(controls[index]) }
        var helperExited = false
        var noTouches = false
        val helper = RootHelperIdentity(77, 1234L)
        val record = RootReleaseRecord(UUID(25, 1L).toString(), helper)
        val idleDispatcher = RootRecoveryProbeTest.idle
        val busyDispatcher = idleDispatcher.replace("InboundQueue: <empty>", "InboundQueue: length=1")
        val probe = RootRecoveryProbe(awaitSample = {}, runner = RootCommandRunner { command, _ ->
            val observation = if (command.contains("/proc/77/stat")) {
                if (helperExited) "DELTA_GONE 77" else
                    "77 (helper) S " + List(18) { "0" }.joinToString(" ") + " 1234 1 2"
            } else if (noTouches) idleDispatcher else busyDispatcher
            RootCommandResult.Success(observation)
        })
        repeat(10_000) { index ->
            val fault = variants[random.nextInt(variants.size)]
            val faultStep = random.nextInt(fixture.size)
            val context = "seed=$seed cycle=$index fault=$fault step=$faultStep"
            counts[fault.ordinal]++
            val old = RootOfflineSimulator.replay(fixture, UUID(25, index.toLong()).toString(),
                fault = fault, faultStep = faultStep)
            val terminal = when (fault) {
                RootOfflineSimulator.Fault.STOP -> "STOPPED"
                RootOfflineSimulator.Fault.UNCONFIRMED_CANCEL -> "UNCONFIRMED"
                else -> "TRANSPORT"
            }
            assertEquals(context, RootSequenceOutcome(terminal, faultStep), old.outcome)
            assertEquals(context, if (terminal == "UNCONFIRMED") 1 else 0, old.activeAtEnd)
            helperExited = false
            noTouches = old.activeAtEnd == 0
            assertEquals(context, RootRecoveryResult.HELPER_ALIVE, probe.verify(record))
            helperExited = true
            if (!noTouches) {
                assertEquals(context, RootRecoveryResult.DISPATCHER_UNCONFIRMED, probe.verify(record))
                // Independent idle snapshot arrives only after the simulated receiver releases.
                noTouches = true
            }
            assertEquals(context, RootRecoveryResult.CONFIRMED, probe.verify(record))
            val next = RootOfflineSimulator.replay(fixture, UUID(26, index.toLong()).toString())
            assertEquals(context, RootSequenceOutcome("OK", fixture.size), next.outcome)
            assertEquals(context, 16, next.dispatches)
            assertEquals(context, 0, next.activeAtEnd)
        }
        assertTrue(counts.all { it > 1_000 })
        println("RootOffline recoveryCycles=${counts.sum()} seed=$seed byFault=${counts.joinToString()}")
    }

    @Test fun sustainedControllerChurnDispatchesAtLeastTenThousandActionsOnOneClock() {
        val memory = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val allocationStart = memory?.currentThreadAllocatedBytes
        val planningStart = System.nanoTime()
        val fixture = score(5_000, spacing = 400, hold = { if (it == 4_999) 60_000 else 45 }) { index ->
            listOf(octave[index % octave.size], RootInputTarget.SEMITONE)
        }
        val planNs = System.nanoTime() - planningStart
        val allocationAfterPlan = memory?.currentThreadAllocatedBytes
        val replayStart = System.nanoTime()
        val replay = RootOfflineSimulator.replay(fixture)
        val replayNs = System.nanoTime() - replayStart
        val allocationAfterReplay = memory?.currentThreadAllocatedBytes
        assertEquals(RootSequenceOutcome("OK", 5_000), replay.outcome)
        assertEquals(30_000, replay.dispatches)
        assertEquals(0, replay.activeAtEnd)
        assertTrue(replay.elapsedMs in 2_059_700L..2_059_800L)
        println("RootOffline actions=${replay.dispatches} plannedMs=${fixture.last().releaseAtMs} virtualMs=${replay.elapsedMs} fixtureNs=$planNs uploadAndExecuteNs=$replayNs")
        if (allocationStart != null && allocationStart >= 0 && allocationAfterPlan != null && allocationAfterReplay != null) {
            println("RootOffline fixtureAllocatedBytes=${allocationAfterPlan - allocationStart} " +
                "uploadAndExecuteAllocatedBytes=${allocationAfterReplay - allocationAfterPlan}")
        }
    }

    @Test fun shuffledChunksAndReplayIdsCannotMutateTheCommittedSequence() {
        val seed = 0x5C0A2
        val random = Random(seed)
        val fixture = score(8)
        val upload = RootSequenceUpload(fixture.size, requireTyped = true)
        fixture.indices.shuffled(random).filter { it != 0 }.forEach { index ->
            assertFalse("seed=$seed index=$index", upload.append(index, RootSequenceProtocol.encode(fixture[index])))
        }
        fixture.forEachIndexed { index, step ->
            val payload = RootSequenceProtocol.encode(step)
            assertTrue(upload.append(index, payload))
            assertFalse(upload.append(index, payload))
        }
        assertEquals(fixture, upload.commit())
        assertEquals(null, upload.commit())
    }

    private fun overlapping(target: RootInputTarget) = listOf(RootSequenceStep(15,
        listOf(stroke(target, 0, 44), stroke(RootInputTarget.NOTE_1, 15, 100)), sourceIndex = 0))

    private fun score(
        count: Int,
        spacing: Long = 260,
        hold: (Int) -> Long = { 60L },
        pickKey: (Int) -> Int = { it % 8 },
        transitions: (Int) -> List<RootInputTarget> = { emptyList() },
    ): List<RootSequenceStep> = List(count) { index ->
        val targets = transitions(index)
        val lead = 92L * targets.size
        val strokes = targets.mapIndexed { slot, target ->
            stroke(target, 92L * slot, 44, (slot - 1).takeIf { it >= 0 })
        } + stroke(RootInputTarget.note(pickKey(index)), lead, hold(index), targets.indices.lastOrNull())
        val gap = when {
            index == 0 -> 0L
            pickKey(index - 1) == pickKey(index) && lead == 0L -> 42L
            else -> 18L
        }
        RootSequenceStep(index * spacing + lead, strokes, gap, sourceIndex = index)
    }

    private fun stroke(target: RootInputTarget, at: Long, hold: Long, predecessor: Int? = null) =
        RootStroke(target.wireId.toFloat(), 10f, at, hold, target, predecessor)
}
