package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.R
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSearchTest {
    @Test fun hapticsSearchOpensAppearance() {
        val hit = searchSettings("振动", SettingsEntry.entries) {
            if (it == R.string.haptics_aliases) "振动 震动" else ""
        }.single()
        assertEquals(SettingsPage.APPEARANCE, hit.page)
        assertEquals("studio/haptics", hit.anchor)
    }

    @Test fun equivalentOctaveIsDiscoverableInPlaybackSettings() {
        val hits = searchSettings("八度", SettingsEntry.entries) {
            if (it == R.string.preview_octave) "等价八度" else ""
        }
        assertEquals(listOf(SettingsPage.PLAYBACK), hits.map { it.page })
    }

    @Test fun localizedControlTitleRanksBeforeAliasMatches() {
        val entries = listOf(SettingsEntry.DEFAULT_RANGE, SettingsEntry.DEFAULT_SPEED, SettingsEntry.LANGUAGE)
        val words = mapOf(
            R.string.studio_default_range to "默认范围",
            R.string.settings_range_aliases to "播放范围 默认速度",
            R.string.default_speed to "默认速度",
            R.string.settings_speed_aliases to "默认速度 倍速",
            R.string.language to "语言",
        )
        assertEquals(listOf(SettingsEntry.DEFAULT_SPEED, SettingsEntry.DEFAULT_RANGE),
            searchSettings(" 默认速度 ", entries) { words[it].orEmpty() })
    }

    @Test fun searchesLocalizedTermsWithoutCaseAndWhitespaceSensitivity() {
        val entries = listOf(SettingsEntry.DEFAULT_SPEED, SettingsEntry.ANIMATION)
        val words = mapOf(
            R.string.default_speed to "Default speed",
            R.string.settings_speed_aliases to "tempo playback rate",
            R.string.reduced_effects to "Reduce effects",
        )
        assertEquals(listOf(SettingsEntry.DEFAULT_SPEED),
            searchSettings("  PLAYBACK   SpeeD   ", entries) { words[it].orEmpty() })
        assertEquals(emptyList<SettingsEntry>(),
            searchSettings("playback WiFi", entries) { words[it].orEmpty() })
        assertEquals(emptyList<SettingsEntry>(),
            searchSettings("  ", entries) { words[it].orEmpty() })
    }
}
