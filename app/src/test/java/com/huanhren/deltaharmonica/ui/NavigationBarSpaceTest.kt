package com.huanhren.deltaharmonica.ui

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationBarSpaceTest {
    @Test fun floatingGlassKeepsTheScrollingViewportBehindTheEntireBar() {
        val density = Density(2.625f)
        val fraction = mutableFloatStateOf(0f)
        val space = NavigationBarSpace(188, density, fraction, overlay = true)
        with(density) {
            for (step in 0..20) {
                fraction.floatValue = step / 20f
                assertEquals(0, space.viewport.calculateBottomPadding().roundToPx())
                assertEquals(188, space.hidden.calculateBottomPadding().roundToPx())
                assertEquals(visibleNavigationPixels(188, fraction.floatValue),
                    space.visible.calculateBottomPadding().roundToPx())
            }
        }
    }

    @Test fun draggingAndReversingKeepTheSameLastScrollPosition() {
        val density = Density(2.625f)
        val fraction = mutableFloatStateOf(0f)
        for (height in listOf(0, 127, 174, 195)) {
            val bar = NavigationBarSpace(height, density, fraction)
            for (step in (0..80) + (79 downTo 0)) {
                fraction.floatValue = step / 80f
                with(density) {
                    val outside = bar.visible.calculateBottomPadding().roundToPx()
                    val tail = bar.hidden.calculateBottomPadding().roundToPx()
                    assertEquals(visibleNavigationPixels(height, fraction.floatValue), outside)
                    assertEquals(height, outside + tail)
                    assertEquals(height, bar.height.roundToPx())
                }
            }
        }
    }

    @Test fun boundariesDoNotMoveOutsideTheScreen() {
        assertEquals(147, visibleNavigationPixels(147, -.02f))
        assertEquals(147, visibleNavigationPixels(147, 0f))
        assertEquals(0, visibleNavigationPixels(147, 1f))
        assertEquals(0, visibleNavigationPixels(147, 1.02f))
    }
}
