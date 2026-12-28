package com.huanhren.deltaharmonica.playback

import com.huanhren.deltaharmonica.midi.*
import com.huanhren.deltaharmonica.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class VisualPreviewTest {
    private val layout = DefaultLayouts.create()
    private fun score(count: Int = 3, duration: Long = 1000): PreviewScore {
        val script = PerformanceScript(2, layout.profile!!.id, ScriptConverter.fingerprint(layout.profile, layout),
            "audio.mid", 0, MonophonyPolicy.HIGHEST_NOTE, false, List(count) {
                ScriptEvent(it * duration, duration, 69, "NOTE_6", Region.NATURAL, false)
            }, tempos = listOf(ScriptTempo(1000, 1000000)),
            timeSignatures = listOf(ScriptTimeSignature(3000, 3, 4)),
            provenance = ScriptProvenance("CLEAN", emptyList(), 0, 0))
        return requireNotNull(PreviewScore.prepare(script, layout, false))
    }

    @Test fun semitoneFreePreviewPlaysEveryAttackAndPreservesRealRests() {
        val source = score().script.copy(events = listOf(
            ScriptEvent(0, 180, 61, "NOTE_1", Region.NATURAL, true),
            ScriptEvent(240, 160, 61, "NOTE_1", Region.NATURAL, true),
            ScriptEvent(400, 200, 85, "NOTE_8", Region.HIGH, true),
        ))
        val preview = requireNotNull(PreviewScore.prepare(source, layout, true))
        assertEquals(listOf(60, 60, 84), preview.notes.map { it.midiNote })
        assertEquals(source.events.map { it.startTimeMs to it.durationMs },
            preview.notes.map { it.startTimeMs to it.durationMs })
        assertEquals(61, preview.plannedAt(0)?.sourcePitch(source))
        assertEquals(60, preview.at(0)?.midiNote)
        for (start in listOf(0L, 240L, 400L)) {
            val data = ShortArray(4096)
            val renderer = ReedPcm(preview, start, preview.duration, PlaybackSpeed.NORMAL)
            assertEquals(data.size, renderer.render(data, 0))
            val fft = PcmSpectrum()
            fft.written(data, data.size, 0)
            val expected = frequency(if (start == 400L) 84 else 60)
            assertTrue(abs(fft.analyze(data.size.toLong()).peakHz - expected) < 8)
        }
        assertNull(preview.at(180))
        assertEquals(60, preview.at(240)?.midiNote)
        assertEquals(84, preview.at(599)?.midiNote)
        assertEquals(600L, preview.duration)
        assertTrue(preview.notes.none { it.semitoneEnabled })
        val restored = requireNotNull(PreviewScore.prepare(source, layout, false))
        assertEquals(listOf(61, 61, 85), restored.notes.map { it.midiNote })
        assertEquals(source.events, restored.notes)
    }

    @Test fun rollBoundsGridChangesAndAutoScroll() {
        val song = score(20)
        assertEquals(0, song.firstVisible(999))
        assertEquals(1, song.firstVisible(1000))
        assertNull(song.at(20000))
        assertTrue(song.overview.any { it > 0 })
        val window = RollWindow(song.duration, 10000, 2f)
        assertEquals(9000, window.left)
        assertEquals(10000L, window.time(window.fraction(10000)))
        assertEquals(17000, RollWindow(song.duration, 19999, 2f).left)
        assertEquals(listOf(0L to 1L, 3000L to 2L, 6000L to 3L),
            song.meter.visible(RollWindow(song.duration, 0, 1f)))
    }

    @Test fun harmonicPeakComesFromPlayedPcmNotFutureWrites() {
        val song = score()
        for (step in listOf(10, 20, 27, 40)) {
            val renderer = ReedPcm(song, 500, 1500, step)
            val data = ShortArray(4096)
            assertEquals(data.size, renderer.render(data, 0))
            assertTrue(data.any { it.toInt() != 0 })
            val fft = PcmSpectrum()
            fft.written(data, data.size, 2048)
            assertEquals(0, fft.analyze(2048).peakHz)
            val active = fft.analyze(6144)
            assertTrue(abs(active.peakHz - 440) < 7)
            // The 2x selection enters at 250 ms of the 3.6 s crescendo.
            assertTrue(active.bars.max() in 0.4f..0.75f)
            assertEquals(1500L, renderer.position(renderer.frames))
            assertEquals((960000L + step - 1) / step, renderer.scoreFrames)
        }
    }

    private class Sink : PreviewOutput {
        override var head = 0L
        var accepted = 0
        var started = false
        var closed = false
        override fun start(short: Boolean) { started = true }
        override fun write(pcm: ShortArray, offset: Int, size: Int): Int {
            check(!closed)
            return minOf(173, size).also { accepted += it }
        }
        override fun close() { closed = true }
    }

    @Test fun outputHeadOwnsPauseResumeSpeedSeekRangeAndPageReattachment() = runTest {
        val sinks = mutableListOf<Sink>()
        val player = PreviewPlayer({ Sink().also { sinks.add(it) } }, StandardTestDispatcher(testScheduler))
        player.load(score(), 1.0)
        player.select(500, 1300)
        player.toggle()
        runCurrent()
        assertTrue(sinks.single().started)
        assertTrue(sinks.single().accepted >= 4096)
        advanceTimeBy(300)
        assertEquals(500L, player.state.value.position)
        fun play100ms() {
            // Advance within the actual accepted queue, allowing another partial refill.
            for (head in listOf(2400L, 4800L + LOOKAHEAD)) {
                assertTrue(head <= sinks.last().accepted)
                sinks.last().head = head
                advanceTimeBy(20)
            }
        }
        play100ms()
        val full = player.state
        assertEquals(600, full.value.position)
        assertTrue(abs(full.value.spectrum.peakHz - 440) < 7)
        player.pause()
        advanceTimeBy(500)
        val mini = player.state
        assertSame(full, mini)
        assertTrue(sinks.single().closed)
        assertEquals(600, mini.value.position)
        assertTrue(mini.value.spectrum.peakHz > 0)
        player.toggle()
        runCurrent()
        play100ms()
        assertEquals(700, full.value.position)
        player.speed(2.0)
        runCurrent()
        play100ms()
        assertEquals(900, full.value.position)
        player.seek(1200)
        runCurrent()
        assertTrue(sinks.last().accepted >= 4096)
        sinks.last().head = 2400L
        advanceTimeBy(20)
        repeat(12) {
            if (sinks.last().accepted < 2400 + LOOKAHEAD + TAIL_FRAMES) {
                sinks.last().head = sinks.last().accepted.toLong()
                advanceTimeBy(20)
            }
        }
        assertEquals(2400 + LOOKAHEAD + TAIL_FRAMES, sinks.last().accepted)
        sinks.last().head = sinks.last().accepted.toLong()
        advanceTimeBy(20)
        assertEquals(PreviewMode.IDLE, mini.value.mode)
        assertEquals(500, mini.value.position)
        assertEquals(0, full.value.spectrum.peakHz)
        player.select(0, 3000)
        player.seek(1600)
        player.stop()
        assertEquals(0, full.value.position)
        assertTrue(sinks.all { it.closed })
        player.release()
    }

    @Test fun rapidTrackChangesAndPauseLoopsReleaseAllOutputs() = runTest {
        val sinks = mutableListOf<Sink>()
        val player = PreviewPlayer({ Sink().also { sinks.add(it) } }, StandardTestDispatcher(testScheduler))
        val a = score()
        val b = score(6)
        repeat(80) {
            player.load(if (it % 2 == 0) a else b, 1.0)
            player.toggle()
            runCurrent()
            player.pause()
            player.toggle()
            runCurrent()
            assertEquals(1, sinks.count { !it.closed })
        }
        player.release()
        runCurrent()
        assertTrue(sinks.all { it.closed })
        assertNull(player.state.value.score)
    }

    @Test fun planEdgesAndFinalTailSurviveOddBlockSizesAtAllSpeeds() {
        val song = score(3, 101)
        for (step in PlaybackSpeed.MIN..PlaybackSpeed.MAX) {
            val pcm = ReedPcm(song, 0, song.duration, step)
            val expected = (303L * 960 + step - 1) / step
            assertEquals(expected, pcm.scoreFrames)
            assertEquals(303L, pcm.position(expected + LOOKAHEAD))
            assertEquals(302L, pcm.position(expected + LOOKAHEAD - 1))
            val buffer = ShortArray(137)
            var offset = 0L
            var lastAudible = 0L
            while (offset < pcm.frames) {
                val count = pcm.render(buffer, offset)
                assertTrue(count > 0)
                for (i in 0 until count) {
                    if (buffer[i].toInt() != 0) lastAudible = offset + i
                }
                offset += count
            }
            assertEquals(expected + LOOKAHEAD + TAIL_FRAMES, offset)
            assertTrue(lastAudible in expected + LOOKAHEAD + RELEASE_FRAMES - 480 until expected + LOOKAHEAD + RELEASE_FRAMES)
        }
    }

    @Test fun largeScoreAndLongFrameClockStayBounded() {
        val song = score(100000, 2000)
        assertEquals(99999, song.firstVisible(199999999))
        assertEquals(384 * song.rows, song.overview.size)
        val pcm = ReedPcm(song, 0, song.duration, 10)
        assertTrue(pcm.frames > 0xffffffffL)
        assertEquals(100000000L, pcm.position(9600000000L + LOOKAHEAD))
        val fft = PcmSpectrum()
        val data = ShortArray(512)
        repeat(1000) {
            val start = 9600000000L + it * 512L
            fft.written(data, pcm.render(data, start), start)
            if (it % 2 == 1) assertTrue(fft.analyze(start + 512).bars.all { value -> value in 0f..1f })
        }
    }
}

