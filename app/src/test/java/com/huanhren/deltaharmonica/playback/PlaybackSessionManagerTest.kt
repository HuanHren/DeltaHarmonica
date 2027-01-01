package com.huanhren.deltaharmonica.playback

import org.junit.Assert.*
import org.junit.Test

class PlaybackSessionManagerTest {
    @Test fun oneReportPerConfirmedSession() {
        val manager = PlaybackSessionManager()
        val reported = mutableListOf<String>()
        repeat(2) {
            val owner = requireNotNull(manager.beginSession("abc") {})
            manager.recordConfirmedHistory(owner, 1) { reported.add(it) }
            assertTrue(manager.attachRunner(owner, PlaybackRunner()))
            for (count in listOf(0, 1, 1, 2)) manager.recordConfirmedHistory(owner, count) { reported.add(it) }
            manager.finishSession(owner, PlaybackProgress())
            manager.recordConfirmedHistory(owner, 1) { reported.add(it) }
        }
        assertEquals(listOf("abc", "abc"), reported)
        manager.close()
    }

    @Test fun repeatedHardwarePauseRetainsProgressAndOnlyPlayResumes() {
        val manager = PlaybackSessionManager()
        val owner = requireNotNull(manager.beginSession("synthetic") {})
        val runner = PlaybackRunner()
        assertTrue(manager.attachRunner(owner, runner))
        manager.progress.value = PlaybackProgress(total = 3, completed = 1, phase = PlaybackStatus.PLAYING)
        repeat(2) { assertTrue(manager.pausePlayback(owner)) }
        assertTrue(runner.pauseRequested)
        assertFalse(runner.stopRequested)
        assertEquals(1, manager.progress.value.completed)
        manager.progress.value = manager.progress.value.copy(phase = PlaybackStatus.PAUSED)
        assertTrue(manager.pausePlayback(owner))
        assertTrue(runner.pauseRequested)
        assertTrue(manager.togglePause())
        assertFalse(runner.pauseRequested)
        assertEquals(1, manager.progress.value.completed)
    }

    @Test fun independentOwnersCannotStopEachOtherAndCloseIsIdempotent() {
        val a = PlaybackSessionManager()
        val b = PlaybackSessionManager()
        var cancelled = 0
        val first = requireNotNull(a.beginSession("1") { cancelled++ })
        val second = requireNotNull(b.beginSession("2") { fail("Wrong session cancelled") })
        assertFalse(a.stopPlayback(second))
        assertFalse(b.finishSession(first, PlaybackProgress()))
        a.close()
        a.close()
        assertEquals(1, cancelled)
        assertTrue(a.finishSession(first, PlaybackProgress()))
        assertNull(a.beginSession("3") {})
        assertTrue(b.owns(second))
        assertTrue(b.finishSession(second, PlaybackProgress()))
        b.close()
    }
}
