package com.huanhren.deltaharmonica.ui

import org.junit.Assert.*
import org.junit.Test

class PlayerInteractionTest {
    @Test fun slopAndDominantAxisSeparateScrollingFromSeeking() {
        assertNull(dragAxis(7f, -7f, 10f))
        assertEquals(DragAxis.Vertical, dragAxis(-13f, 19f, 10f))
        assertEquals(DragAxis.Horizontal, dragAxis(-17f, 11f, 10f))
        assertEquals(DragAxis.Vertical, dragAxis(10f, -10f, 10f))
    }

    @Test fun diagnosticsReadOnlyTheVisiblePageAndClampStaleState() {
        val page = DiagnosticPage(100_003, requested = 2_001)
        assertEquals(2000, page.index)
        assertEquals(2000, page.last)
        assertEquals(listOf(100_000, 100_001, 100_002), page.indices.toList())
        assertEquals(0 until 50, DiagnosticPage(50, -1).indices)
        assertEquals(0, DiagnosticPage(50, 1).last)
        assertTrue(DiagnosticPage(0, 99).indices.isEmpty())
        assertEquals(50 until 100, DiagnosticPage(100_003, 1).indices)
    }
}
