package com.huanhren.deltaharmonica.overlay

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OverlayVolumeSourceTest {
    @Test fun externalVolumeChangesRefreshTheLabelAndButtonLimitsWhileObserved() = runTest {
        var level = 0
        val volume = OverlayVolumeSource(backgroundScope, read = { OverlayMediaVolume(level, 0, 10, true) }, adjust = {})
        val observer = backgroundScope.launch { volume.snapshots.collect {} }
        runCurrent()
        assertEquals(0, volume.snapshots.value?.percent)
        assertFalse(requireNotNull(volume.snapshots.value).canLower)

        level = 10
        advanceTimeBy(500)
        runCurrent()
        assertEquals(100, volume.snapshots.value?.percent)
        assertTrue(requireNotNull(volume.snapshots.value).canLower)
        assertFalse(requireNotNull(volume.snapshots.value).canRaise)
        observer.cancel()
    }

    @Test fun volumeMonitoringStopsWhenBothControlsLeaveAndRefreshesAfterAnAdjustment() = runTest {
        var level = 4
        var reads = 0
        val volume = OverlayVolumeSource(backgroundScope, read = {
            reads++
            OverlayMediaVolume(level, 0, 8, true)
        }, adjust = { level += it })
        runCurrent()
        assertEquals(0, reads)
        val main = backgroundScope.launch { volume.snapshots.collect {} }
        val session = backgroundScope.launch { volume.snapshots.collect {} }
        runCurrent()
        assertEquals(1, reads)
        main.cancel()
        volume.change(1)
        runCurrent()
        assertEquals(62, volume.snapshots.value?.percent)
        session.cancel()
        runCurrent()
        val finalReads = reads
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(finalReads, reads)
    }
}
