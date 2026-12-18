package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.input.RootInputConstraints
import com.huanhren.deltaharmonica.input.RootInputTarget
import com.huanhren.deltaharmonica.input.RootOfflineSimulator
import com.huanhren.deltaharmonica.input.RootSequencePlanner
import com.huanhren.deltaharmonica.midi.MidiParser
import com.huanhren.deltaharmonica.midi.Monophony
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.ScriptCodec
import com.huanhren.deltaharmonica.midi.ScriptConverter
import com.huanhren.deltaharmonica.model.Coordinates
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.model.ReferenceDisplay
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.model.ScreenSize
import java.io.ByteArrayOutputStream
import javax.sound.midi.MetaMessage
import javax.sound.midi.MidiEvent
import javax.sound.midi.MidiSystem
import javax.sound.midi.Sequence
import javax.sound.midi.ShortMessage
import javax.sound.midi.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScorePreparationFixtureTest {
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
    private val profile = requireNotNull(layout.profile)

    @Test fun sampleLRetunesChromaticNotesWithoutMovingTheScoreClockOrDroppingTheTail() {
        val input = Sequence(Sequence.PPQ, 500, 1)
        input.tracks.single().apply {
            note(0, 40, 60)
            note(75, 50, 63)
            note(331, 160, 53)
            note(540, 60, 75)
            note(901, 3_001, 62)
            note(4_002, 60, 51)
        }
        val midi = MidiParser.parse(write(input, format = 0))
        val script = ScriptConverter.convert(midi, "chromatic.mid", 0, MonophonyPolicy.HIGHEST_NOTE, 0, profile, layout).script
        // A valid older score may have saved the same pitch using the semitone toggle.
        val imported = script.copy(events = script.events.map { event ->
            if (event.midiNote == 53) {
                event.copy(noteKeyId = "NOTE_3", pitchRegion = Region.LOW, semitoneEnabled = true)
            } else event
        }).let { ScriptCodec.decode(ScriptCodec.encode(it)) }
        val plan = PlaybackPlanner.plan(imported, layout, Region.NATURAL, false, 1, 5, 2.0,
            rootTiming = RootPlaybackTiming(), skipSemitone = true)

        assertTrue(plan.fatalErrors.toString(), plan.isPlayableSelection(5))
        assertEquals(3, plan.adjustedSemitoneNotes)
        assertEquals(listOf(1, 2, 3, 4, 5), plan.events.map { it.sourceIndex })
        assertEquals(listOf(62, 53, 74, 62, 50), plan.events.map { it.event.midiNote })
        assertEquals(listOf(1, 3, 1, 1, 1), plan.events.map { it.noteKeyIndex })
        assertEquals(listOf(0L, 128L, 233L, 413L, 1964L), plan.events.map { it.requestedStartMs })
        assertEquals(imported.events.drop(1).map { it.durationMs }, plan.events.map { it.event.durationMs })
        assertTrue(plan.events.none { it.semitoneSwitch || it.event.semitoneEnabled })
        val tail = plan.events.last()
        assertEquals(1_964L, tail.predictedStartMs)
        assertEquals(65L, tail.predictedEndMs - tail.predictedStartMs)
        assertEquals(2_029L, plan.estimatedTotalMs)
        // With the following attack outside the selection the whole long note rings out.
        val sustained = PlaybackPlanner.plan(imported, layout, Region.NATURAL, false, 4, 1, 2.0,
            rootTiming = RootPlaybackTiming(), skipSemitone = true)
        assertEquals(0L, sustained.events.single().predictedStartMs)
        assertEquals(1_501L, sustained.estimatedTotalMs)
        verifyRootReplay("L-skip-semitone", plan)
    }

    @Test fun sampleMConsumesTheTempoTrackAndKeepsTheCompleteMonophonicTail() {
        val input = Sequence(Sequence.PPQ, 120, 3)
        input.tracks[0].apply {
            add(MidiEvent(MetaMessage(0x51, byteArrayOf(0x07, 0xa1.toByte(), 0x20), 3), 0))
            add(MidiEvent(MetaMessage(0x51, byteArrayOf(0x0f, 0x42, 0x40), 3), 120))
        }
        input.tracks[1].apply {
            note(0, 480, 60)
            note(60, 60, 67)
        }
        input.tracks[2].note(240, 60, 64)
        val midi = MidiParser.parse(write(input, format = 1))
        val policy = MonophonyPolicy.HIGHEST_NOTE
        val merged = Monophony.convert(midi.tracks.flatMap { it.notes }, policy)
        assertEquals(listOf(60, 67, 60, 64, 60), merged.notes.map { it.pitch })
        assertEquals(listOf(250L, 250L, 1_000L, 500L, 1_500L), merged.notes.map { it.durationMs })

        // The library keeps the existing selected-track contract for Type 1 scores.
        val selected = ScriptConverter.convert(midi, "multi-track.mid", 1, policy, 0, profile, layout)
        val script = ScriptCodec.decode(ScriptCodec.encode(selected.script))
        assertEquals(3, selected.compatibility.trackCount)
        assertEquals(2, selected.compatibility.sourceNoteCount)
        assertEquals(2, selected.compatibility.retainedSourceNoteCount)
        assertEquals(3, selected.compatibility.monophonicCount)
        assertEquals(listOf(60, 67, 60), script.events.map { it.midiNote })
        assertEquals(listOf(0L, 250L, 500L), script.events.map { it.startTimeMs })
        assertEquals(listOf(250L, 250L, 3_000L), script.events.map { it.durationMs })
        assertEquals(3_500L, midi.durationMs)

        val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 3, 1.0,
            rootTiming = RootPlaybackTiming())
        assertTrue(plan.fatalErrors.toString(), plan.isPlayableSelection(3))
        assertEquals(listOf(0, 1, 2), plan.events.map { it.sourceIndex })
        assertTrue(plan.events.zipWithNext().all { (a, b) -> a.predictedEndMs <= b.predictedStartMs })
        val tail = plan.events.last()
        assertEquals(500L, tail.predictedStartMs)
        assertEquals(3_000L, tail.predictedEndMs - tail.predictedStartMs)
        assertEquals(3_500L, plan.estimatedTotalMs)
        verifyRootReplay("M-multi-track", plan)
    }

    private fun verifyRootReplay(name: String, plan: PlaybackPlan) {
        val display = ScreenSize(2670, 1200)
        val points = layout.targets.associate { it.id to Coordinates.toScreen(it.position, display) }
        val timeline = RootSequencePlanner.build(plan, points)
        assertEquals(plan.events.map { it.sourceIndex }, timeline.map { it.sourceIndex })
        val expectedTargets = plan.events.map { RootInputTarget.note(requireNotNull(it.noteKeyIndex)) }
        assertEquals(expectedTargets, timeline.map { it.strokes.last().target })
        assertTrue(timeline.all { RootInputConstraints.accepts(it.strokes) })
        val result = RootOfflineSimulator.replay(timeline, csv = RootOfflineSimulator.reportCsv(name))
        assertEquals("OK", result.outcome.status)
        assertEquals(plan.events.size, result.outcome.completed)
        assertEquals(2 * timeline.sumOf { it.strokes.size }, result.dispatches)
        assertEquals(0, result.activeAtEnd)
    }

    private fun Track.note(tick: Long, duration: Long, pitch: Int) {
        add(MidiEvent(ShortMessage(ShortMessage.NOTE_ON, 0, pitch, 96), tick))
        add(MidiEvent(ShortMessage(ShortMessage.NOTE_ON, 0, pitch, 0), tick + duration))
    }

    private fun write(sequence: Sequence, format: Int): ByteArray = ByteArrayOutputStream().use {
        check(MidiSystem.write(sequence, format, it) > 0)
        it.toByteArray()
    }
}
