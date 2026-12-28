package com.huanhren.deltaharmonica.playback

import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class ReedDynamicsTest {
    private fun render(pitch: Int, duration: Int): DoubleArray {
        val synth = MelodicaAudioEngine(12345)
        synth.noteOn(pitch, hold = duration * 48L)
        repeat(LOOKAHEAD) { synth.sample() }
        return DoubleArray((duration + 100) * 48) { synth.sample() }
    }

    private fun DoubleArray.level(from: Int, to: Int) =
        sqrt((from * 48 until to * 48).sumOf { this[it] * this[it] } / ((to - from) * 48))

    // Ratios to a held reference. Median bands from the 38 isolated game pitches.
    private fun median(ms: Int, from: Int, to: Int) = (48..85).map { pitch ->
        val sustained = render(pitch, 2000)
        val stroke = if (ms == 2000) sustained else render(pitch, ms)
        stroke.level(from, to) / sustained.level(145, 205)
    }.sorted().let { (it[18] + it[19]) / 2 }

    @Test fun sustainedAttacksLeaveMoreRoomToRiseThanShortTaps() {
        val rise = median(500, 15, 45)
        assertTrue("rise=$rise", rise in .52.. .62)
        assertTrue(median(100, 15, 45) in .46.. .61)
    }

    @Test fun mediumStrokesLosePressureBeforeRelease() {
        val end = median(300, 255, 295)
        assertTrue("hold=$end", end in .78.. .96)
        assertTrue(median(300, 310, 380) in .65.. .86)
    }

    @Test fun bassSustainsEaseOffMoreThanHighReeds() {
        fun ratio(range: IntRange): Double = range.map { pitch ->
            val y = render(pitch, 500)
            y.level(510, 570) / y.level(395, 425)
        }.sorted()[range.count() / 2]
        val low = ratio(49..61)
        val high = ratio(72..84)
        assertTrue("low=$low high=$high", high - low > .08)
    }

    @Test fun longerTailsRelaxWithoutSuppressingTheSwell() {
        val halfSecond = median(500, 510, 580)
        assertTrue("release=$halfSecond", halfSecond in .71.. .94)
        val long = median(2000, 2010, 2080)
        assertTrue("long=$long", long in 1.15..1.55)
    }

    @Test fun veryShortTapsEstablishPressureInTheFirstTwentyMilliseconds() {
        val front = median(50, 0, 20)
        assertTrue("tap onset $front", front in .17.. .26)
        assertTrue(median(50, 15, 45) < .40)
    }

    @Test fun bassDecaysMoreQuicklyThanHighReedsAfterTheInitialRelease() {
        fun tailRatio(pitch: Int): Double {
            val synth = MelodicaAudioEngine(12345)
            synth.noteOn(pitch, hold = 500 * 48L)
            repeat(LOOKAHEAD + 500 * 48) { synth.sample() }
            val tail = DoubleArray(360 * 48) { synth.sample() }
            return tail.level(210, 360) / tail.level(10, 85)
        }
        val low = (48..62).map(::tailRatio).sorted()[7]
        val high = (72..85).map(::tailRatio).sorted()[7]
        assertTrue("late release low=$low high=$high", low in .32.. .40 && high in .43.. .50)
    }
}
