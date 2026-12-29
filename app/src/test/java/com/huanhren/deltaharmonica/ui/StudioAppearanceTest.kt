package com.huanhren.deltaharmonica.ui

import android.content.SharedPreferences
import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.*
import org.junit.Test

class StudioAppearanceTest {
    @Test fun hapticsDefaultOnAndPersistIndependentlyOfAnimation() {
        val storage = MapSharedPreferences()
        val prefs = PlayerPreferences(storage)
        assertTrue(prefs.appearance.value.haptics)
        prefs.updateAppearance { copy(haptics = false, reducedEffects = true) }
        val reopened = PlayerPreferences(storage)
        assertFalse(reopened.appearance.value.haptics)
        reopened.updateAppearance { copy(haptics = true) }
        val restored = PlayerPreferences(storage).appearance.value
        assertTrue(restored.haptics)
        assertTrue(restored.reducedEffects)
    }

    @Test fun pitchOptionsDefaultOnAndRememberIndependentChoices() {
        val storage = MapSharedPreferences()
        val prefs = PlayerPreferences(storage)
        assertTrue(prefs.equivalentOctave)
        assertTrue(prefs.skipSemitone)
        assertTrue(MidiWorkspace().run { equivalentOctave && skipSemitone })

        prefs.skipSemitone = false
        val restored = PlayerPreferences(storage)
        assertFalse(restored.skipSemitone)
        assertTrue(restored.equivalentOctave)
        restored.equivalentOctave = false
        restored.skipSemitone = true
        assertFalse(PlayerPreferences(storage).equivalentOctave)
        assertTrue(PlayerPreferences(storage).skipSemitone)
    }

    @Test fun defaultSpeedReadsLegacyFastThenPersistsFractionalSteps() {
        val storage = MapSharedPreferences(mutableMapOf("fast" to true))
        val prefs = PlayerPreferences(storage)
        assertEquals(2.0, prefs.speed.value, 0.0)
        prefs.setSpeed(1.35)
        assertEquals(1.35, PlayerPreferences(storage).speed.value, 0.0)
        prefs.setSpeed(0.75)
        assertEquals(0.75, PlayerPreferences(storage).speed.value, 0.0)
        assertThrows(IllegalArgumentException::class.java) { prefs.setSpeed(1.23) }
    }

    @Test fun navigationAlwaysIncludesHomeLibraryPlayAndSettingsInOrder() {
        val allFour = listOf(StudioTab.HOME, StudioTab.LIBRARY, StudioTab.PLAYER, StudioTab.SETTINGS)
        assertEquals(allFour, StudioAppearance().tabs)
        assertEquals(allFour, StudioAppearance(navigationStyle = NavigationStyle.FLOATING).tabs)
        assertEquals(allFour, StudioAppearance(navigation = setOf(StudioTab.LIBRARY, StudioTab.PLAYER, StudioTab.SETTINGS)).tabs)
        assertEquals(allFour, StudioAppearance(navigation = emptySet()).tabs)
    }

    @Test fun playerPreferencesUpgradesLegacyThreeTabLayoutAcrossDockedAndFloatingBars() {
        for (style in listOf(NavigationStyle.DOCKED, NavigationStyle.FLOATING)) {
            val prefs = MapSharedPreferences(
                mutableMapOf(
                    "studio_tabs" to setOf("LIBRARY", "PLAYER", "SETTINGS"),
                    "navigation_style" to style.name,
                ),
            )
            val loaded = PlayerPreferences(prefs)
            assertEquals(
                listOf(StudioTab.HOME, StudioTab.LIBRARY, StudioTab.PLAYER, StudioTab.SETTINGS),
                loaded.appearance.value.tabs,
            )
            assertEquals(style, loaded.appearance.value.navigationStyle)
            assertEquals(
                setOf("HOME", "LIBRARY", "PLAYER", "SETTINGS"),
                prefs.getStringSet("studio_tabs", null),
            )
        }
    }

    @Test fun resizeKeepsFiniteBounds() {
        assertEquals(.8f, StudioAppearance().resize(.3f).scale)
        assertEquals(1.1f, StudioAppearance().resize(2f).scale)
        assertEquals(1f, StudioAppearance().resize(Float.NaN).scale)
        assertEquals(.905f, StudioAppearance().resize(.905f).scale)
    }

    @Test fun gestureChoosesVisibleSlotsAndTracksContinuouslyInLtrAndRtl() {
        assertEquals(0, studioTabAt(-20f, 320f, 4, false))
        assertEquals(1, studioTabAt(110f, 320f, 4, false))
        assertEquals(2, studioTabAt(200f, 320f, 4, false))
        assertEquals(3, studioTabAt(340f, 320f, 4, false))
        assertEquals(3, studioTabAt(20f, 320f, 4, true))

        assertEquals(0f, studioTabProgressAt(40f, 320f, 4, false), 0.001f)
        assertEquals(1.5f, studioTabProgressAt(160f, 320f, 4, false), 0.001f)
        assertEquals(3f, studioTabProgressAt(280f, 320f, 4, false), 0.001f)
        assertEquals(3f, studioTabProgressAt(40f, 320f, 4, true), 0.001f)
        assertEquals(0f, studioTabProgressAt(280f, 320f, 4, true), 0.001f)
    }

    @Test fun folmeSpringsSettlePromptlyAndPreserveVelocityOnReversal() {
        val spring = MusicMotion.tabTrackSpring().vectorize(Float.VectorConverter)
        val initial = androidx.compose.animation.core.AnimationVector1D(0f)
        val target = androidx.compose.animation.core.AnimationVector1D(3f)
        val zeroVel = androidx.compose.animation.core.AnimationVector1D(0f)
        val durationMs = spring.getDurationNanos(initial, target, zeroVel) / 1_000_000L
        assertTrue("Tab settle spring took ${durationMs}ms", durationMs in 120L..650L)

        val midNanos = 90_000_000L
        val midPosScalar = spring.getValueFromNanos(midNanos, initial, target, zeroVel).value
        val midVelScalar = spring.getVelocityFromNanos(midNanos, initial, target, zeroVel).value
        assertTrue("Expected displacement mid-transition", midPosScalar in 0.1f..2.9f)
        assertTrue("Expected forward velocity mid-transition", midVelScalar > 0f)
        // Reversing mid-flight starts from exact midPos and midVel without discontinuity.
        val midPos = androidx.compose.animation.core.AnimationVector1D(midPosScalar)
        val midVel = androidx.compose.animation.core.AnimationVector1D(midVelScalar)
        val reversedPosAt0 = spring.getValueFromNanos(0L, midPos, initial, midVel).value
        val reversedVelAt0 = spring.getVelocityFromNanos(0L, midPos, initial, midVel).value
        val reversedPosAt16ms = spring.getValueFromNanos(16_000_000L, midPos, initial, midVel).value
        assertEquals(midPosScalar, reversedPosAt0, 0.0001f)
        assertEquals(midVelScalar, reversedVelAt0, 0.0001f)
        // Positive forward momentum smoothly decelerates before turning back toward initial.
        assertTrue("Reversed trajectory jumped discontinuously", kotlin.math.abs(reversedPosAt16ms - midPosScalar) < 0.5f)
    }

    @Test fun visualCapabilitiesKeepBlurAndGlassIndependentAndRespectAnimatorDisablement() {
        val appearance = StudioAppearance(blur = true, glass = false)
        assertEquals(SurfaceEffects(true, false), appearance.effects(33, false))
        assertEquals(SurfaceEffects(false, false), appearance.effects(32, false))
        assertEquals(SurfaceEffects(false, false), appearance.effects(36, true))
        assertEquals(SurfaceEffects(false, true), appearance.copy(blur = false, glass = true).effects(36, false))
        assertEquals(
            SurfaceEffects(false, false),
            StudioAppearance(blur = true, glass = true).effects(36, lowRam = false, animatorsEnabled = false),
        )
        assertEquals(
            SurfaceEffects(false, false),
            StudioAppearance(blur = true, glass = true, reducedEffects = true).effects(36, lowRam = false, animatorsEnabled = true),
        )
    }
}

private class MapSharedPreferences(
    private val values: MutableMap<String, Any?> = mutableMapOf(),
) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = key in values
    override fun edit(): SharedPreferences.Editor = Editor(values)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private class Editor(private val target: MutableMap<String, Any?>) : SharedPreferences.Editor {
        private val staged = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { staged[key] = values?.toSet() }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) target.clear()
            removals.forEach(target::remove)
            staged.forEach { (key, value) ->
                if (value == null) target.remove(key) else target[key] = value
            }
        }
    }
}
