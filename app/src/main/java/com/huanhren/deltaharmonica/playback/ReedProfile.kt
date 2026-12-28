package com.huanhren.deltaharmonica.playback

import kotlin.math.PI
import kotlin.math.sin

/** Per-pitch harmonic magnitudes, sampled at successive stages of a held note. */
internal class ReedProfile private constructor(midi: Int, magnitudes: IntArray) {
    val frames = intArrayOf(0, 60, 120, 190, 300, 500, 750, 980, 1400, 1900, 2400, 2900, 3400, 3900)
        .apply { for (i in indices) this[i] *= FRAMES_PER_MS }

    private val waves = Array(frames.size) { FloatArray(LENGTH + 1) }

    init {
        require(magnitudes.size == (frames.size - 1) * PARTIALS)
        for (stage in 1..frames.lastIndex) {
            val wave = waves[stage]
            for (k in 1..PARTIALS) {
                if (frequency(midi) * k >= RATE * .49) break
                val level = magnitudes[(stage - 1) * PARTIALS + k - 1] / 3600f
                if (level == 0f) continue
                val partial = basis[k - 1]
                for (i in 0 until LENGTH) wave[i] += level * partial[i]
            }
            wave[LENGTH] = wave[0]
        }
    }

    fun sample(stage: Int, held: Long, phase: Double): Double {
        val x = phase * (LENGTH.toDouble() / SIZE)
        val i = x.toInt()
        val a = read(waves[stage], i, x - i)
        if (stage == frames.lastIndex) return a
        val b = read(waves[stage + 1], i, x - i)
        return a + (b - a) * (held - frames[stage]) / (frames[stage + 1] - frames[stage])
    }

    private fun read(wave: FloatArray, i: Int, f: Double) = wave[i] + (wave[i + 1] - wave[i]) * f

    companion object {
        private const val LENGTH = 1024
        private const val PARTIALS = 24
        // Shared phases keep adjacent stages coherent and spread harmonic peaks.
        private val basis = Array(PARTIALS) { k ->
            FloatArray(LENGTH) { i ->
                sin(2 * PI * (k + 1) * i / LENGTH + PI * k * (k + 1) / PARTIALS).toFloat()
            }
        }
        private val bank = Array(38) { i -> ReedProfile(i + 48, reedMagnitudes(i + 48)) }
        fun forPitch(midi: Int) = bank.getOrNull(midi - 48)
    }
}
