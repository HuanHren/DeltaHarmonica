package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.data.OnlineSongOrigin
import com.huanhren.deltaharmonica.data.SongLibraryItem
import com.huanhren.deltaharmonica.data.SongSourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class UnifiedMusicStateTest {
    @Test
    fun onlineSongItemMapsCleanlyToCanonicalOnlineFavoriteEntry() {
        val origin = OnlineSongOrigin(
            remoteId = "score-01",
            updatedAt = 1_700_000_000_000L,
            composer = "Hydra",
            uploader = "Delta",
            tags = listOf("Theme", "Solo"),
            bpm = 132.0,
            difficulty = 3,
            remoteDurationMs = 94_000L,
            noteCount = 240,
            sourceTranspose = 2,
            userTranspose = -1,
        )
        val item = SongLibraryItem(
            id = "00000000-0000-0000-0000-000000000001",
            displayName = "My Custom Name",
            originalFileName = "Dawn Breeze.dfhs",
            sourceType = SongSourceType.ONLINE_DFHS,
            createdAt = 100L,
            updatedAt = 200L,
            originalArtifact = "original",
            playbackScriptArtifact = "script.json",
            eventCount = 236,
            durationMs = 93_500L,
            sourceTrack = 0,
            monophonyPolicy = "HIGHEST_NOTE",
            transpose = 1,
            warnings = emptyList(),
            contentHash = "a".repeat(64),
            scriptHash = "b".repeat(64),
            online = origin,
        )

        val entry = item.toOnlineFavoriteEntry()
        assertEquals("score-01", entry.id)
        assertEquals("Dawn Breeze", entry.title)
        assertEquals("Hydra", entry.composer)
        assertEquals("Delta", entry.uploader)
        assertEquals(listOf("Theme", "Solo"), entry.tags)
        assertEquals(3, entry.difficulty)
        assertEquals(132.0, entry.bpm, 0.001)
        assertEquals(94_000L, entry.durationMs)
        assertEquals(240, entry.noteCount)
        assertEquals(1_700_000_000_000L, entry.updatedAt)
    }
}
