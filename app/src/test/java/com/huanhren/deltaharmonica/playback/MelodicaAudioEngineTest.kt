package com.huanhren.deltaharmonica.playback

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MelodicaAudioEngineTest {
    @Test fun equalTemperamentAndRenderedFundamentals() {
        val expected = mapOf(48 to 130.812783, 60 to 261.625565, 61 to 277.182631,
            69 to 440.0, 72 to 523.251131, 84 to 1046.502261)
        val engine = MelodicaAudioEngine(12345)
        for (midi in 0..127) {
            if (midi > 0) assertEquals(2.0.pow(1.0 / 12), frequency(midi) / frequency(midi - 1), 1e-12)
            engine.noteOn(midi, hold = 480)
            repeat(480 + TAIL_FRAMES) { assertTrue(engine.sample().isFinite()) }
        }
        for ((midi, hz) in expected) {
            assertEquals(hz, frequency(midi), .000001)
            val synth = MelodicaAudioEngine(12345)
            synth.noteOn(midi)
            // Phase advance of the fundamental over ten periods of the fully developed LFO.
            val distance = (RATE * 10 / 5.1).roundToInt()
            val data = DoubleArray(RATE + distance + 4800) { synth.sample() }
            fun phase(start: Int): Double {
                var re = 0.0
                var im = 0.0
                for (i in start until start + 4800) {
                    val a = 2 * PI * hz * i / RATE
                    val v = data[i] * (1 - cos(2 * PI * (i - start) / 4800))
                    re += v * cos(a)
                    im -= v * sin(a)
                }
                assertTrue("midi=$midi projection=" + hypot(re, im), hypot(re, im) > 1.0)
                return atan2(im, re)
            }
            val d = phase(RATE + distance) - phase(RATE)
            val measured = hz + atan2(sin(d), cos(d)) * RATE / (2 * PI * distance)
            println("midi=$midi measuredHz=$measured")
            assertEquals(hz, measured, .01)
        }
    }

    @Test fun exactEnvelopeAndIndependentReleases() {
        val points = mapOf(0 to .0, 12 to .025, 160 to .055, 800 to .09, 1600 to .135,
            2600 to .19, 3600 to .24, 8000 to .24)
        for ((ms, gain) in points) assertEquals(gain, swellAt(ms * 48L), 1e-12)
        assertEquals(.04, swellAt(86 * 48L), 1e-12)
        for (duration in listOf(100, 500, 2000, 4000)) {
            val synth = MelodicaAudioEngine(12345)
            val handle = synth.noteOn(69)
            val data = DoubleArray(duration * 48 + LOOKAHEAD + TAIL_FRAMES + 100)
            for (i in data.indices) {
                if (i == duration * 48) synth.noteOff(handle)
                data[i] = synth.sample()
            }
            val end = duration * 48 + LOOKAHEAD
            assertEquals(LOOKAHEAD + 1, data.indexOfFirst { abs(it) > 1e-8 })
            assertEquals(end + RELEASE_FRAMES - 1, data.indexOfLast { it != 0.0 })
            assertTrue((end until end + 480).maxOf { abs(data[it]) } > .02)
            assertTrue((end + RELEASE_FRAMES until data.size).maxOf { abs(data[it]) } < .00025)
            assertEquals(0, synth.active)
        }
        val synth = MelodicaAudioEngine()
        repeat(100) {
            val a = synth.noteOn(60)
            val b = synth.noteOn(60)
            repeat(4800) { synth.sample() }
            synth.noteOff(a)
            repeat(TAIL_FRAMES - 1) { synth.sample() }
            assertEquals(2, synth.active)
            synth.sample()
            assertEquals(1, synth.active)
            synth.noteOff(b)
            repeat(TAIL_FRAMES) { synth.sample() }
            assertEquals(0, synth.active)
        }
    }

    @Test fun stableMixAndVolume() {
        val synth = MelodicaAudioEngine(12345)
        var max = 0.0
        val before = System.nanoTime()
        repeat(60) { second ->
            repeat(8) { synth.noteOn(48 + (it * 4 + second) % 32, hold = RATE.toLong()) }
            repeat(RATE) { max = max(max, abs(synth.sample())) }
        }
        println("60s eight voices ms=${(System.nanoTime() - before) / 1e6} peak=$max")
        assertTrue(max in .1..0.9991)
        repeat(32) { synth.noteOn(69, elapsed = 4L * RATE) }
        repeat(RATE) { assertTrue(abs(synth.sample()) < 1.0) }
        synth.volume = 0.0
        repeat(RATE) { synth.sample() }
        repeat(1000) { assertEquals(0.0, synth.sample(), 1e-10) }
        synth.volume = 1.0
        repeat(RATE) { synth.sample() }
        assertTrue((1..4800).maxOf { abs(synth.sample()) } > .1)
    }

    @Test fun measuredRangeAndTail() {
        val profiles = (48..85).map { midi ->
            val data = reedMagnitudes(midi)
            assertTrue(data.toList().chunked(24).all { row -> row.any { it > 0 } })
            data.toList()
        }
        assertEquals(38, profiles.distinct().size)
        assertNull(ReedProfile.forPitch(47))
        assertNull(ReedProfile.forPitch(86))
        val synth = MelodicaAudioEngine(12345)
        synth.noteOn(60, hold = 150L * FRAMES_PER_MS)
        repeat(LOOKAHEAD + 150 * FRAMES_PER_MS) { synth.sample() }
        val release = DoubleArray(TAIL_FRAMES) { synth.sample() }
        fun rms(ms: Int) = sqrt((0 until 2400).sumOf {
            release[ms * FRAMES_PER_MS + it].pow(2)
        } / 2400)
        assertTrue(rms(200) > .005)
        assertTrue(rms(350) < rms(200))
        assertEquals(0.0, release.last(), 0.0)
    }

    @Test fun renderComparisonPhrase() {
        val synth = MelodicaAudioEngine(12345)
        val pcm = ByteBuffer.allocate(11500 * 48 * 2).order(ByteOrder.LITTLE_ENDIAN)
        fun note(midi: Int, duration: Int) = synth.noteOn(midi, hold = duration * 48L)
        repeat(11500) { ms ->
            when (ms) {
                0 -> note(48, 500)
                700 -> note(60, 100)
                1000 -> note(61, 500)
                1500 -> note(69, 2000)
                3700 -> note(72, 500)
                4400 -> note(84, 500)
                5100 -> note(69, 4000)
                9300 -> { note(60, 2000); note(64, 2000); note(67, 2000) }
            }
            repeat(48) { pcm.putShort((synth.sample() * 32767).roundToInt().toShort()) }
        }
        // Keep the legacy comparison window fixed and drain the remaining release.
        repeat(TAIL_FRAMES) { synth.sample() }
        assertEquals(0, synth.active)
        File("build/melodica/native.pcm").apply { requireNotNull(parentFile).mkdirs(); writeBytes(pcm.array()) }
    }
}
