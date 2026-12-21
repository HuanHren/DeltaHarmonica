package com.huanhren.deltaharmonica.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class StudioFeedbackTest {
    @Test fun staleDismissDoesNotRemoveANewerIdenticalNotice() {
        val feedback = StudioFeedback()
        feedback.show("Saved")
        val first = requireNotNull(feedback.current)
        feedback.show("Saved")
        feedback.dismiss(first)
        val second = requireNotNull(feedback.current)
        assertEquals("Saved", second.text)
        feedback.dismiss(second)
        assertNull(feedback.current)
    }

    @Test fun swipeRequires56DpInEitherDirectionAtTheCurrentDensity() {
        val density = Density(2.5f)
        assertFalse(shouldDismissNotice(139f, density))
        assertFalse(shouldDismissNotice(-139f, density))
        assertTrue(shouldDismissNotice(140f, density))
        assertTrue(shouldDismissNotice(-140f, density))
        assertTrue(shouldDismissNotice(56f, Density(1f)))
    }

    @Test fun lightFollowsLocalTouchAndClampsExtendedTouchTargets() {
        val size = Size(120f, 80f)
        assertEquals(Offset(28f, 62f), highlightCenter(Offset(28f, 62f), size))
        assertEquals(Offset(0f, 80f), highlightCenter(Offset(-8f, 102f), size))
        assertEquals(Offset(120f, 0f), highlightCenter(Offset(126f, -2f), size))
        assertEquals(Offset(60f, 40f), highlightCenter(Offset.Unspecified, size))
    }

    @Test fun dragDeformsBothAxesWithoutUnboundedStretchOnFastReversals() {
        assertEquals(Offset(1f, 1f), lensScale(1f, 1f, 0f))
        val right = lensScale(1.2f, 1.1f, 200f)
        assertEquals(1.5f, right.x, .001f)
        assertEquals(.88f, right.y, .001f)
        val left = lensScale(1.2f, 1.1f, -200f)
        assertEquals(1f, left.x, .001f)
        assertEquals(1.32f, left.y, .001f)
    }

    @Test fun flatDeviceKeepsItsLastLightDirectionAndPortraitAndLandscapeAgree() {
        assertEquals(35f, gravityAngle(.2f, .1f, 0, 35f))
        assertEquals(0f, gravityAngle(0f, 9f, 0, 15f))
        assertEquals(0f, gravityAngle(9f, 0f, 1, 15f))
        assertEquals(45f, gravityAngle(6f, 6f, 0, 0f))
    }

    @Test fun wideRailKeepsShortLandscapeWindowsOnTheBottomBar() {
        assertFalse(useStudioRail(839.dp, 700.dp))
        assertFalse(useStudioRail(900.dp, 412.dp))
        assertTrue(useStudioRail(840.dp, 480.dp))
    }

    @Test fun ambientLightFreezesDuringPauseAndSkipsTimeSpentInBackground() {
        val light = AmbientClock()
        light.frame(100L)
        light.frame(600L)
        assertEquals(500L, light.elapsedMs)
        light.pause()
        light.frame(30_000L)
        assertEquals(500L, light.elapsedMs)
        light.frame(30_080L)
        assertEquals(580L, light.elapsedMs)
    }
}
