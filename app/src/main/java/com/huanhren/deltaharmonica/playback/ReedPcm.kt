package com.huanhren.deltaharmonica.playback

import kotlin.math.*

internal const val CLOCK = FRAMES_PER_MS * PlaybackSpeed.NORMAL

/** Performance projections already use device milliseconds, including unscaled control times. */
internal class ReedPcm(
    private val score: PreviewScore, val start: Long, val end: Long, step: Int,
    selectionStart: Long = start, private val tailOffset: Int = 0,
) {
    val step = score.renderStep(step)
    private val engine = MelodicaAudioEngine()
    private fun frame(ms: Long) = ((ms - start) * CLOCK + step - 1) / step
    val scoreFrames = frame(end)
    val frames = scoreFrames + TAIL_FRAMES + LOOKAHEAD - tailOffset
    fun tailFrame(head: Long) = (head - LOOKAHEAD - scoreFrames + tailOffset)
        .coerceIn(-1L, TAIL_FRAMES - 1L).toInt()
    fun position(head: Long) = start + (head - LOOKAHEAD).coerceIn(0L, scoreFrames) * step / CLOCK
    private var index = score.firstVisible(start)
    private var next = 0L
    private var fadeStart = -1L

    // Only game simulation knows the monophonic switch behaviour. Keep the score
    // renderer independent, and never damp a selection for a note outside it.
    private fun nextGap(index: Int, up: Long): Long {
        if (score.simulation == null) return Long.MAX_VALUE
        val following = score.notes.getOrNull(index + 1) ?: return Long.MAX_VALUE
        if (following.startTimeMs >= end) return Long.MAX_VALUE
        return ((following.startTimeMs - up) * CLOCK / step).coerceAtLeast(0)
    }

    init {
        // A seek into a gap or a pause during the final decay must not retrigger the key.
        // Recover only still-audible voices from this selection, never earlier notes.
        if (selectionStart < start) {
            for (i in min(index, score.notes.lastIndex) downTo 0) {
                val n = score.notes[i]
                if (n.startTimeMs >= start) continue
                val up = min(end, n.startTimeMs + n.durationMs)
                if (up > start) continue
                val released = (start - up) * CLOCK / this.step + tailOffset
                if (up <= selectionStart || released >= RELEASE_FRAMES) break
                val gap = nextGap(i, up)
                if (released >= gap) break
                engine.resumeTail(n.midiNote, (up - n.startTimeMs) * CLOCK / this.step, released.toInt(), gap)
                fadeStart = LOOKAHEAD.toLong()
            }
        }
    }

    fun render(buffer: ShortArray, offset: Long): Int {
        if (offset != next) {
            // Nonzero initial offset for a long seek. Subsequent calls stream consecutively.
            require(next == 0L)
            index = score.firstVisible(position(offset + LOOKAHEAD))
        }
        val count = min(buffer.size.toLong(), frames - offset).toInt()
        for (i in 0 until count) {
            val now = offset + i
            while (now < scoreFrames && index < score.notes.size) {
                val n = score.notes[index]
                if (n.startTimeMs > start && frame(n.startTimeMs) > now) break
                val until = frame(min(end, n.startTimeMs + n.durationMs))
                if (until > now) {
                    val elapsed = if (next == 0L && i == 0) (start - n.startTimeMs) * CLOCK / step + now else 0L
                    engine.noteOn(n.midiNote, elapsed.coerceAtLeast(0), until - now,
                        nextGap(index, n.startTimeMs + n.durationMs))
                    if (elapsed > 0) fadeStart = now + LOOKAHEAD
                }
                index++
            }
            var sample = engine.sample()
            if (fadeStart >= 0 && now >= fadeStart) {
                val age = now - fadeStart
                if (age < 4 * FRAMES_PER_MS) sample *= age / (4.0 * FRAMES_PER_MS)
                else fadeStart = -1L
            }
            buffer[i] = (sample * 32767).roundToInt().toShort()
        }
        next = offset + count
        return count
    }
}

/** Only samples accepted by AudioTrack enter this ring. Read a trailing window at the playback head. */
internal class PcmSpectrum {
    private val ring = ShortArray(16384)
    private val n = 4096
    private val real = DoubleArray(n)
    private val imag = DoubleArray(n)
    private val hann = DoubleArray(n) { .5 - .5 * cos(2 * PI * it / (n - 1)) }
    private val cosines = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sines = DoubleArray(n / 2) { -sin(2 * PI * it / n) }
    private val bands = IntArray(n / 2) { (ln(max(1, it) * RATE / n / 55.0) * 9).toInt().coerceIn(0, 47) }

    fun written(data: ShortArray, count: Int, offset: Long, from: Int = 0) {
        for (i in 0 until count) ring[(offset + i).toInt() and ring.lastIndex] = data[from + i]
    }

    fun analyze(head: Long): Spectrum {
        imag.fill(0.0)
        for (i in 0 until n) {
            val pos = head - n + i
            real[Integer.reverse(i) ushr 20] = if (pos < 0) 0.0 else ring[pos.toInt() and ring.lastIndex] * hann[i]
        }
        var half = 1
        while (half < n) {
            for (base in 0 until n step half * 2) for (k in 0 until half) {
                val a = base + k
                val b = a + half
                val twiddle = k * n / (half * 2)
                val c = cosines[twiddle]
                val s = sines[twiddle]
                val x = real[b] * c - imag[b] * s
                val y = real[b] * s + imag[b] * c
                real[b] = real[a] - x
                imag[b] = imag[a] - y
                real[a] += x
                imag[a] += y
            }
            half *= 2
        }
        val bars = FloatArray(48)
        var peak = 0.0
        var bin = 0
        for (i in 1 until n / 2) {
            val amplitude = sqrt(real[i] * real[i] + imag[i] * imag[i]) / (n * 8192.0)
            if (amplitude > peak) { peak = amplitude; bin = i }
            val level = (1.0 + log10(max(1e-5, amplitude)) / 3).coerceIn(0.0, 1.0)
            bars[bands[i]] = max(bars[bands[i]], level.toFloat())
        }
        return Spectrum(bars, if (peak < .001) 0 else (bin * RATE.toDouble() / n).roundToInt())
    }
}

internal data class Spectrum(val bars: FloatArray = FloatArray(48), val peakHz: Int = 0)


