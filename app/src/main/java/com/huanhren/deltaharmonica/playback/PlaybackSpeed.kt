package com.huanhren.deltaharmonica.playback

import kotlin.math.roundToInt

/** One step is 1/20 of the original tempo. Integer steps keep all three controls in sync. */
internal object PlaybackSpeed {
    const val NORMAL = 20
    const val MIN = 10
    const val MAX = 40

    fun value(step: Int) = step.coerceIn(MIN, MAX).toDouble() / NORMAL

    fun step(speed: Double): Int {
        require(speed in 0.5..2.0)
        val step = (speed * NORMAL).roundToInt()
        require(value(step) == speed)
        return step
    }

    fun label(speed: Double) = speed.toString().removeSuffix(".0") + "×"

    // Divide first. Even a valid timestamp near the script limit could overflow if multiplied by 20.
    fun scale(timeMs: Long, step: Int): Long =
        (timeMs / step) * NORMAL + ((timeMs % step) * NORMAL + step / 2) / step
}
