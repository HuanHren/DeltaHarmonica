package com.huanhren.deltaharmonica.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.huanhren.deltaharmonica.ui.theme.nativeThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class NativeThemeTest {
    @Test fun standardThemesKeepNativeSurfacesAndReadablePrimaryActions() {
        listOf(false, true).forEach { dark ->
            val native = if (dark) darkColorScheme() else lightColorScheme()
            val palette = nativeThemeColors(dark)
            assertEquals(native.background, palette.background)
            assertEquals(native.surface, palette.surface)
            assertEquals(native.surfaceContainer, palette.surfaceContainer)
            assertEquals(native.onSurfaceSecondary, palette.onSurfaceSecondary)
            assertTrue(contrast(palette.primary, palette.onPrimary) >= 4.5f)
            assertTrue(contrast(palette.primary, palette.background) >= 4.5f)
            assertTrue(contrast(palette.primary, palette.surface) >= 4.5f)
            assertTrue(contrast(palette.error, palette.surface) >= 4.5f)
            assertTrue(contrast(palette.error, palette.background) >= 4.5f)
            assertTrue(contrast(palette.error, palette.onError) >= 4.5f)
            assertTrue(contrast(palette.secondaryContainer, palette.onSecondaryContainer) >= 3f)
        }
    }

    @Test fun savedSeedsChangeTheAccentWithoutChangingTheNativeSurface() {
        listOf(false, true).forEach { dark ->
            val standard = nativeThemeColors(dark)
            StudioSeed.entries.forEach { seed ->
                val palette = nativeThemeColors(dark, Color(seed.hex))
                assertEquals(standard.surface, palette.surface)
                assertEquals(standard.background, palette.background)
                assertNotEquals(seed.name, standard.primary, palette.primary)
                assertTrue(seed.name, contrast(palette.primary, palette.onPrimary) >= 4.5f)
                assertTrue(seed.name, contrast(palette.primary, palette.surface) >= 4.5f)
                assertTrue(seed.name, contrast(palette.primary, palette.background) >= 4.5f)
                assertTrue(seed.name, contrast(palette.primaryContainer, palette.onPrimaryContainer) >= 4.5f)
            }
        }
    }

    @Test fun surfacesStaySolidWhenTheSdkDeviceOrUserDisablesEffects() {
        val appearance = StudioAppearance(blur = true, glass = true)
        listOf(26, 32).forEach { sdk -> assertEquals(SurfaceEffects(false, false), appearance.effects(sdk, false)) }
        assertEquals(SurfaceEffects(false, false), appearance.effects(37, true))
        assertEquals(SurfaceEffects(false, false), appearance.copy(reducedEffects = true).effects(37, false))
        assertEquals(SurfaceEffects(true, false), appearance.copy(glass = false).effects(33, false))
        assertEquals(SurfaceEffects(false, true), appearance.copy(blur = false).effects(33, false))
    }

    private fun contrast(first: Color, second: Color): Float {
        val luminance = first.luminance()
        val other = second.luminance()
        return (maxOf(luminance, other) + .05f) / (minOf(luminance, other) + .05f)
    }
}
