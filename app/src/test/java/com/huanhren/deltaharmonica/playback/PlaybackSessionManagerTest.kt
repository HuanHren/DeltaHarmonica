package com.huanhren.deltaharmonica.playback

import org.junit.Assert.*
import org.junit.Test

class PlaybackSessionManagerTest {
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
