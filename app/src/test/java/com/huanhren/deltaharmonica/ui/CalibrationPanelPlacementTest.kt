package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.model.ScreenPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationPanelPlacementTest {
    @Test
    fun shortLandscapeFitsAboveMarkers() {
        val keys = listOf(ScreenPoint(80f, 190f), ScreenPoint(160f, 190f), ScreenPoint(240f, 190f))
        val frame = placeCalibrationPanel(
            CalibrationPanelFrame(8, 8, 424, 284), 320, 320, 96, 220, keys, 28, ScreenPoint(8f, 8f),
        )

        assertNotNull(frame)
        requireNotNull(frame)
        assertEquals(320, frame.width)
        assertTrue(frame.top + frame.height <= 162)
        assertEquals(8, frame.top)
    }

    @Test
    fun compactCapsuleMovesAwayFromSavedAnchorWhenItCoversATarget() {
        val frame = placeCalibrationPanel(
            CalibrationPanelFrame(8, 8, 300, 160), 140, 140, 48, 48,
            listOf(ScreenPoint(260.5f, 32.5f)), 28, ScreenPoint(168f, 8f),
        )

        assertNotNull(frame)
        requireNotNull(frame)
        assertTrue(frame.left + frame.width <= 232 || frame.top >= 61)
    }

    @Test
    fun panelReportsNoFitWhenClearanceLeavesNoUsableFootprint() {
        val frame = placeCalibrationPanel(
            CalibrationPanelFrame(0, 0, 160, 72), 160, 120, 48, 72,
            listOf(ScreenPoint(80f, 36f)), 28, ScreenPoint(0f, 0f),
        )

        assertNull(frame)
    }
}
