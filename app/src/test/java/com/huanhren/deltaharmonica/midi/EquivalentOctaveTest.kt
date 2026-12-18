package com.huanhren.deltaharmonica.midi

import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.data.*
import com.huanhren.deltaharmonica.ui.*
import com.huanhren.deltaharmonica.online.*
import com.huanhren.deltaharmonica.playback.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EquivalentOctaveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val layout = DefaultLayouts.create(1).copy(referenceDisplay = ReferenceDisplay(2670, 1200))
    private val profile = requireNotNull(layout.profile)
    private val policy = MonophonyPolicy.HIGHEST_NOTE
    private val timing = ScriptTiming(480, emptyList(), emptyList())

    @Test fun exactAndNearestSemitonesWithActualKeyConstraints() {
        val resolve = PitchMapper.octaveResolver(profile, null)
        assertEquals(60, resolve(60))
        assertEquals(48, resolve(24))
        assertEquals(84, resolve(108))
        assertEquals(49, resolve(37))
        assertEquals(85, resolve(97))
        for (n in 0..127) {
            val result = requireNotNull(resolve(n))
            assertEquals(n % 12, result % 12)
            assertTrue(PitchMapper.candidates(profile, result).isNotEmpty())
            if (PitchMapper.candidates(profile, n).isNotEmpty()) assertEquals(n, result)
        }
        val custom = InstrumentProfile("holes", "test", mapOf(Region.LOW to listOf(36, 74, 96)))
        val sparse = PitchMapper.octaveResolver(custom, setOf(0, 2))
        assertEquals(96, sparse(84))
        assertEquals(37, sparse(49))
        assertNull(sparse(74))
        assertNull(PitchMapper.octaveResolver(profile, emptySet())(60))
    }

    @Test fun preservesBoundariesOrderProvenanceAndSourceAfterTransposition() {
        val notes = listOf(0, 50, 60, 96, 127).mapIndexed { i, p -> MidiNote(112L * i, 78, p, 100, 0) }
        val copy = notes.toList()
        val report = ScriptConverter.convertTrack(notes, "oct.mid", 0, policy, -1, profile, layout, timing,
            equivalentOctave = true)
        val events = report.script.events
        assertEquals(listOf(59, 49, 59, 83, 78), events.map { it.midiNote })
        assertEquals(listOf(-1, null, null, 95, 126), events.map { it.beforeOctave })
        assertEquals(copy, notes)
        assertEquals(notes.map { it.startMs to it.durationMs }, events.map { it.startTimeMs to it.durationMs })
        assertEquals(report.script, ScriptCodec.decode(ScriptCodec.encode(report.script)))
        assertEquals(0, report.compatibility.unmappedCount)
        assertNull(PlaybackMapping.invalidEvent(report.script, layout))
        val original = ScriptConverter.convertTrack(notes, "oct.mid", 0, policy, -1, profile, layout, timing)
        assertEquals(3, original.compatibility.unmappedCount)
        assertFalse(ScriptCodec.encode(original.script).contains("beforeOctave"))
    }

    @Test fun missingPitchClassIsReportedAndBlocksGamePlan() {
        val thin = layout.copy(targets = layout.targets.filter { it.type != TargetType.NOTE || it.id == "NOTE_1" })
        val report = ScriptConverter.convertTrack(listOf(MidiNote(0, 100, 60, 90, 0), MidiNote(100, 100, 26, 90, 0)),
            "thin.mid", 0, policy, 0, profile, thin, timing, equivalentOctave = true)
        assertEquals(1, report.compatibility.unmappedCount)
        assertFalse(PlaybackPlanner.plan(report.script, thin, Region.LOW, false, 0, 1, 1.0).isPlayableSelection(1))
    }

    @Test fun gameAndPreviewHaveIdenticalPitchAndSkipDecisions() {
        val notes = listOf(24, 25, 63, 108).mapIndexed { i, p -> MidiNote(i * 500L, 300, p, 90, 0) }
        val script = ScriptConverter.convertTrack(notes, "play.mid", 0, policy, 0, profile, layout, timing,
            equivalentOctave = true).script
        for (skip in listOf(false, true)) {
            val plan = PlaybackPlanner.plan(script, layout, Region.HIGH, false, 0, 4, 1.5,
                rootTiming = RootPlaybackTiming(), skipSemitone = skip)
            val preview = requireNotNull(PreviewScore.prepare(script, layout, skip))
            assertTrue(plan.fatalErrors.toString(), plan.isPlayableSelection(4))
            assertEquals(plan.events.map { it.sourceIndex }, preview.plan.events.map { it.sourceIndex })
            assertEquals(plan.events.map { it.event.midiNote }, preview.notes.map { it.midiNote })
            assertEquals(4, preview.notes.size)
            assertEquals(if (skip) listOf(48, 48, 62, 84) else listOf(48, 49, 63, 84),
                preview.notes.map { it.midiNote })
            assertEquals(3, preview.folded)
            assertEquals(listOf(24, 25, 63, 108), plan.events.map { it.sourcePitch(script) })
            assertEquals(listOf(48, 49, 63, 84), script.events.map { it.midiNote })
        }
    }

    @Test fun reopeningLibraryRecoversOmittedNotesWithoutWritingTheSourceOrScript() = runBlocking {
        val bytes = "4d546864000000060000000101e04d54726b0000001600901864836080180000904064836080400000ff2f00"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val song = MidiParser.parse(bytes)
        val repo = SongLibraryRepository(tmp.newFolder())
        val stored = ScriptConverter.convert(song, "oct.mid", 0, policy, 0, profile, layout).script
        val item = repo.add("oct.mid", SongSourceType.MIDI, bytes, stored, emptyList())
        val w = MidiWorkspace()
        loadLibrarySong(repo, item.id, w, layout)
        assertTrue(w.equivalentOctave)
        assertEquals(listOf(48, 64), w.report!!.script.events.map { it.midiNote })
        for (enabled in listOf(false, true, true, false, true)) {
            val revision = w.previewRevision
            loadLibrarySong(repo, item.id, w, layout, equivalentOctave = enabled)
            assertEquals(if (enabled) listOf(48, 64) else listOf(64), w.report!!.script.events.map { it.midiNote })
            assertEquals(revision + 1, w.previewRevision)
            assertArrayEquals(bytes, repo.readOriginal(item.id))
            assertEquals(stored, repo.readScript(item.id))
        }
    }

    @Test fun dfhsDerivedFromOriginalCanFoldAllNotes() {
        val raw = "4446485301e003000100e05d01000404000100e00300".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val out = java.io.ByteArrayOutputStream()
        val deflater = java.util.zip.Deflater(-1, true)
        try { java.util.zip.DeflaterOutputStream(out, deflater).use { it.write(raw) } } finally { deflater.end() }
        val compressed = out.toByteArray()
        runBlocking {
            val score = OnlineSongConverter.convertCompressed(compressed, "test.dfhs", policy, 0, profile, layout, true)
            assertEquals(48, score.script.events.single().midiNote)
            assertEquals(0, score.script.events.single().beforeOctave)
            val off = OnlineSongConverter.convertCompressed(compressed, "test.dfhs", policy, 0, profile, layout,
                allowEmpty = true)
            assertEquals(1, off.compatibility.unmappedCount)
            assertTrue(off.script.events.isEmpty())
        }
    }
}
