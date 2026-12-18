package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.data.OnlineSongOrigin
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.model.ReferenceDisplay
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.playback.PlaybackPlanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineOnlineScoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private val entry = OnlineEntry(
        id = "sky.0123456789abcdef01234567",
        title = "Offline generated fixture",
        composer = "",
        uploader = "Test",
        tags = emptyList(),
        difficulty = 0,
        bpm = 0.0,
        durationMs = 0,
        noteCount = 0,
        updatedAt = 1,
    )

    @Test fun syntheticMidiSavesOnceAndPlansAfterReopeningTheLocalLibrary() = runBlocking {
        val directory = temporary.newFolder()
        val library = SongLibraryRepository(directory)
        // Generated one-note MIDI, not downloaded from any provider; no socket or provider client.
        val midi = "4d546864000000060000000101e04d54726b0000000d00903c608360803c0000ff2f00"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val score = CommunityScore.midi(entry, midi)
        val dfhs = DfhsDecoder.decodeBase64(score.payload)
        val layout = DefaultLayouts.create().copy(referenceDisplay = ReferenceDisplay(2400, 1080))
        val conversion = OnlineSongConverter.convertCompressed(
            dfhs, "fixture.dfhs", MonophonyPolicy.HIGHEST_NOTE, 0, requireNotNull(layout.profile), layout,
        )
        val origin = OnlineSongOrigin(entry.id, entry.updatedAt, OnlineSource.SKY.key)
        val saved = library.addOnline("fixture.dfhs", dfhs, conversion.script, conversion.warnings, origin)
        assertEquals(
            saved.id,
            library.addOnline("fixture.dfhs", dfhs, conversion.script, conversion.warnings, origin).id,
        )

        // Construct the repository again from disk, without catalog/cache or an in-memory score.
        val reopened = SongLibraryRepository(directory)
        assertEquals(saved.id, reopened.findOnline(entry.id)?.id)
        reopened.refresh()
        assertEquals(1, reopened.items.value.size)
        assertArrayEquals(dfhs, reopened.readOriginal(saved.id))
        val script = requireNotNull(reopened.readScript(saved.id))
        assertEquals(60, script.events.single().midiNote)
        assertEquals(500L, script.events.single().durationMs)
        val plan = PlaybackPlanner.plan(script, layout, Region.NATURAL, false, 0, 1, 1.0)
        assertTrue(plan.fatalErrors.joinToString(), plan.fatalErrors.isEmpty())
    }

    @Test fun nonMidiResponseCannotBecomeAnOfflineRecord() = runBlocking {
        val directory = temporary.newFolder()
        val library = SongLibraryRepository(directory)
        assertThrows(IllegalArgumentException::class.java) {
            CommunityScore.midi(entry, "<html>fixture error</html>".encodeToByteArray())
        }
        assertTrue(library.items.value.isEmpty())
        val reopened = SongLibraryRepository(directory)
        reopened.refresh()
        assertTrue(reopened.items.value.isEmpty())
    }
}
