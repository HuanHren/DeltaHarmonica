package com.huanhren.deltaharmonica

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MelodicaOutputDeviceTest {
    @Test fun renderPlanThroughRealTrack() {
        requireIsolatedTestHost()
        val layout = DefaultLayouts.create()
        val pitches = intArrayOf(48, 60, 61, 69, 72, 84, 69)
        val holds = intArrayOf(500, 100, 500, 2000, 500, 500, 4000)
        var ms = 0L
        val events = List(21) {
            val i = it % pitches.size
            ScriptEvent(ms, holds[i].toLong(), pitches[i], "NOTE_6", Region.NATURAL, false)
                .also { ms += it.durationMs }
        }
        val profile = requireNotNull(layout.profile)
        val script = PerformanceScript(2, profile.id, ScriptConverter.fingerprint(profile, layout),
            "probe.mid", 0, MonophonyPolicy.HIGHEST_NOTE, false, events,
            provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
        val score = requireNotNull(PreviewScore.prepare(script, layout, false))
        val closed = CountDownLatch(1)
        var first = -1L
        var before = 0L
        var underruns = 0
        var frames = 0L
        var played = 0L
        val player = PreviewPlayer(output = {
            val speaker = Speaker()
            object : PreviewOutput by speaker {
                override val head: Long get() {
                    val pos = speaker.head
                    if (pos > LOOKAHEAD && first < 0) first = SystemClock.elapsedRealtime() - before
                    return pos
                }
                override fun write(pcm: ShortArray, offset: Int, size: Int): Int {
                    underruns = speaker.underruns
                    return speaker.write(pcm, offset, size).also { frames += it }
                }
                override fun close() {
                    played = head
                    speaker.close()
                    closed.countDown()
                }
            }
        })
        try {
            player.load(score, 1.0)
            before = SystemClock.elapsedRealtime()
            player.toggle()
            assertTrue(closed.await(40, TimeUnit.SECONDS))
            Log.i("MelodicaTest", "headMs=$first totalMs=${SystemClock.elapsedRealtime() - before} " +
                "written=$frames played=$played underrunsBeforeLastWrite=$underruns")
            assertTrue(first in 0..2000)
            assertEquals(ms * FRAMES_PER_MS + TAIL_FRAMES + LOOKAHEAD, frames)
            assertTrue(played >= frames)
            assertEquals(0, underruns)
            assertFalse(player.state.value.failed)
        } finally {
            player.release()
        }
    }
}
