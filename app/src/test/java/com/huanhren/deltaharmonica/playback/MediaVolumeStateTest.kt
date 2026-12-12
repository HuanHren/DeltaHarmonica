package com.huanhren.deltaharmonica.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaVolumeStateTest {
    @Test
    fun percentageNormalizesAgainstNonZeroMinimumVolume() {
        val state = MediaVolumeState(level = 5, minimum = 1, maximum = 11, fixed = false)
        assertEquals(40, state.percent)
        assertTrue(state.adjustable)
        assertTrue(state.canLower)
        assertTrue(state.canRaise)
    }

    @Test
    fun boundariesDisableFurtherStepsAndFixedStreamLocksAdjustment() {
        val floor = MediaVolumeState(level = 2, minimum = 2, maximum = 10, fixed = false)
        assertEquals(0, floor.percent)
        assertFalse(floor.canLower)
        assertTrue(floor.canRaise)

        val ceiling = MediaVolumeState(level = 10, minimum = 2, maximum = 10, fixed = false)
        assertEquals(100, ceiling.percent)
        assertTrue(ceiling.canLower)
        assertFalse(ceiling.canRaise)

        val fixed = MediaVolumeState(level = 6, minimum = 0, maximum = 10, fixed = true)
        assertFalse(fixed.adjustable)
        assertFalse(fixed.canLower)
        assertFalse(fixed.canRaise)
    }
}
