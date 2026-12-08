package com.huanhren.deltaharmonica.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationScrollGestureTest {
    @Test fun smallAlternatingMovesDoNotHideTheBar() {
        val scroll = NavigationScrollGesture(18f)
        repeat(15) {
            assertTrue(scroll.visibleAfterScroll(visible = true, delta = 3f))
            assertTrue(scroll.visibleAfterScroll(visible = true, delta = -3f))
        }
    }

    @Test fun movesInOneDirectionCanCrossTheThreshold() {
        val scroll = NavigationScrollGesture(18f)
        assertTrue(scroll.visibleAfterScroll(visible = true, delta = -7f))
        assertTrue(scroll.visibleAfterScroll(visible = true, delta = -7f))
        assertFalse(scroll.visibleAfterScroll(visible = true, delta = -5f))
    }

    @Test fun motionFromASettledGestureDoesNotCarryIntoTheNextOne() {
        val scroll = NavigationScrollGesture(18f)
        scroll.beginDrag()
        assertTrue(scroll.pointerDown)
        assertTrue(scroll.visibleAfterScroll(visible = true, delta = 17f))
        scroll.endDrag()
        assertFalse(scroll.pointerDown)
        scroll.beginDrag()
        assertTrue(scroll.visibleAfterScroll(visible = true, delta = 3f))
    }

    @Test fun oppositeTravelRestoresTheBarWithoutHidingAgainInTheSameStroke() {
        val scroll = NavigationScrollGesture(18f)
        scroll.beginDrag()
        assertFalse(scroll.visibleAfterScroll(visible = true, delta = -20f))
        assertFalse(scroll.visibleAfterScroll(visible = false, delta = -40f))
        assertFalse(scroll.visibleAfterScroll(visible = false, delta = 7f))
        assertTrue(scroll.visibleAfterScroll(visible = false, delta = 12f))
        assertTrue(scroll.visibleAfterScroll(visible = true, delta = 40f))
        assertFalse(scroll.visibleAfterScroll(visible = true, delta = -20f))
    }
}
