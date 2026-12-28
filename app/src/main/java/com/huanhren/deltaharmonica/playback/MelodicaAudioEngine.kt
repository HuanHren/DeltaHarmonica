package com.huanhren.deltaharmonica.playback

import kotlin.math.*

internal const val RATE = 48_000
internal const val FRAMES_PER_MS = RATE / 1000
internal const val RELEASE_FRAMES = 450 * FRAMES_PER_MS
internal const val TAIL_FRAMES = RELEASE_FRAMES + 10 * FRAMES_PER_MS
internal const val LOOKAHEAD = 6 * FRAMES_PER_MS
internal fun frequency(pitch: Int) = 440.0 * 2.0.pow((pitch - 69) / 12.0)

internal const val SIZE = 4096
private const val VIBRATO_CENTS = 3.2
private val times = intArrayOf(0, 12, 160, 800, 1600, 2600, 3600)
private val gains = doubleArrayOf(0.0, .025, .055, .09, .135, .19, .24)

internal fun swellAt(frame: Long): Double {
    for (i in 1 until times.size) {
        val end = times[i] * FRAMES_PER_MS
        if (frame <= end) {
            val start = times[i - 1] * FRAMES_PER_MS
            return gains[i - 1] + (gains[i] - gains[i - 1]) * (frame - start) / (end - start)
        }
    }
    return gains.last()
}

// A bounded table per harmonic count. All tables share the full PeriodicWave peak.
private object Waves {
    val sine = DoubleArray(SIZE + 1) { sin(2 * PI * it / SIZE) }
    private val harmonics = doubleArrayOf(0.0, 1.0, .616, .153, .061, .557, .282, .091,
        .163, .726, .08, .12, .149, .15, .043, .149, .118)
    private val tables = Array(harmonics.size) { DoubleArray(SIZE + 1) }

    init {
        for (k in 1 until harmonics.size) {
            for (i in 0..SIZE) {
                tables[k][i] = tables[k - 1][i] + harmonics[k] * sine[(i * k) and (SIZE - 1)]
            }
        }
        val peak = tables.last().maxOf { abs(it) }
        for (wave in tables) for (i in wave.indices) wave[i] /= peak
    }

    val steps = DoubleArray(128) { frequency(it) * SIZE / RATE }
    val notes = Array(128) {
        val highest = frequency(it) * 2.0.pow(VIBRATO_CENTS / 1200)
        tables[min(tables.lastIndex, (RATE * .5 / highest).toInt())]
    }

    fun read(table: DoubleArray, phase: Double): Double {
        val i = phase.toInt()
        return table[i] + (phase - i) * (table[i + 1] - table[i])
    }
}

private class Biquad {
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset(hz: Double, bandPass: Boolean) {
        val w = 2 * PI * hz / RATE
        // Web Audio lowpass Q is in dB, bandpass Q is linear.
        val q = if (bandPass) .8 else 10.0.pow(.45 / 20)
        val alpha = sin(w) / (2 * q)
        val scale = 1 / (1 + alpha)
        b0 = (if (bandPass) alpha else (1 - cos(w)) / 2) * scale
        b1 = if (bandPass) 0.0 else 2 * b0
        b2 = if (bandPass) -b0 else b0
        a1 = -2 * cos(w) * scale
        a2 = (1 - alpha) * scale
        z1 = 0.0
        z2 = 0.0
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

// Median shape of isolated 48 kHz strokes, relative to a sustained note of the same pitch.
// The first harmonic table is at 60 ms. Correct the linear ramp into it without changing phase.
private fun attackCorrection(frame: Long, sustain: Double, strength: Double): Double {
    if (frame >= 120 * FRAMES_PER_MS) return 1.0
    val ms = frame.toDouble() / FRAMES_PER_MS
    val ramp = when {
        ms < 12 -> 2.05
        ms < 60 -> 2.05 - .90 * (ms - 12) / 48
        else -> 1.15 - .15 * (ms - 60) / 60
    }
    // Quick taps speak promptly. Sustained reeds build more gradually from 10 to 60 ms.
    val tap = (1.0 - ms / 18).coerceAtLeast(0.0)
    val rise = min((ms - 5) / 15, (60 - ms) / 25).coerceIn(0.0, 1.0)
    // The first 20 ms are relatively stronger in the isolated short-tap samples.
    val front = ((28 - ms) / 20).coerceIn(0.0, 1.0)
    val focus = .11 + .43 * ((.80 - strength) / .31).coerceIn(0.0, 1.0)
    return ramp * (1.0 + .18 * tap * (1 - sustain) - .135 * rise * sustain + front * focus)
}

private fun strokeStrength(frames: Long): Double {
    val ms = frames.toDouble() / FRAMES_PER_MS
    return when {
        ms < 50 -> .49
        ms < 80 -> .49 + .26 * (ms - 50) / 30
        ms < 100 -> .75 + .09 * (ms - 80) / 20
        ms < 180 -> .84 + .16 * (ms - 100) / 80
        else -> 1.0
    }
}

private class Voice {
    var id = 0L
    private var phase = 0.0
    private var vibrato = 0.0
    private var increment = 0.0
    private var table = Waves.sine
    private var age = 0L
    private var remaining = Long.MAX_VALUE
    private var release = -1
    private var profile: ReedProfile? = null
    private var stage = 0
    private var strength = 1.0
    private var sustain = 0.0
    private var pressureDrop = 0.0
    private var tailBend = 0.0
    private var nextAttack = Long.MAX_VALUE
    private var transitionFrames = 0L
    private var noiseIndex = 0
    private val reed = Biquad()
    private val breath = Biquad()

    fun start(key: Long, midi: Int, elapsed: Long, hold: Long, gapFrames: Long) {
        remaining = hold
        id = key
        age = elapsed
        release = -1
        increment = Waves.steps[midi]
        table = Waves.notes[midi]
        profile = ReedProfile.forPitch(midi)
        // Include the elapsed portion after seeking. Saturate before adding an open-ended hold.
        val stroke = min(elapsed, RATE.toLong()) + min(hold, RATE.toLong())
        // In game captures a following attack damps even a ringing reed of another
        // pitch. Keep at least the first two thirds intact at high playback speeds.
        nextAttack = if (gapFrames in 0L until RELEASE_FRAMES && profile != null &&
            hold <= Long.MAX_VALUE - gapFrames - elapsed) elapsed + hold + gapFrames else Long.MAX_VALUE
        transitionFrames = minOf(66L * FRAMES_PER_MS, nextAttack / 3)
        val ms = stroke.toDouble() / FRAMES_PER_MS
        strength = strokeStrength(stroke)
        sustain = ((ms - 100) / 80).coerceIn(0.0, 1.0)
        // Median isolated strokes show a larger end-of-hold drop in the lower register.
        val low = ((72 - midi) / 15.0).coerceIn(0.0, 1.0)
        val long = ((ms - 300) / 200).coerceIn(0.0, 1.0)
        val mediumDrop = .155 + .04 * low
        val longDrop = .085 + .16 * low
        val easing = ((ms - 130) / 65).coerceIn(0.0, 1.0)
        pressureDrop = easing * (mediumDrop + (longDrop - mediumDrop) * long)
        // Sustained bass reeds decay faster than high reeds after the initial release.
        val register = ((midi - 61) / 12.0).coerceIn(0.0, 1.0)
        tailBend = ((ms - 140) / 160).coerceIn(0.0, 1.0) * (.23 * register - .135)
        stage = 0
        phase = 0.0
        vibrato = (elapsed % (10 * RATE)) * VIBRATO_STEP % SIZE
        noiseIndex = (elapsed % RATE).toInt()
        reed.reset(min(8500.0, frequency(midi) * 13), false)
        breath.reset(1800.0, true)
    }

    fun resumeTail(frames: Int) {
        release = frames
        age += frames
        phase = (age * increment) % SIZE
    }

    fun off() {
        if (release >= 0) return
        release = 0
    }

    fun sample(noise: DoubleArray): Double {
        if (remaining == 0L && release < 0) off()
        if (release < 0) {
            remaining--
        }
        // Ease off before a scheduled key-up and carry that level through the decay.
        // Manual key-up freezes the current pressure, even for an open-ended voice.
        val held = age - max(0, release)
        var fade = if (release < 0) 1.0 else max(0.0, 1.0 - release.toDouble() / RELEASE_FRAMES)
        val easeFrames = 80 * FRAMES_PER_MS
        if (profile != null && remaining < easeFrames) {
            fade *= 1.0 - pressureDrop * (1.0 - remaining.toDouble() / easeFrames)
        }
        if (profile != null && release > 80 * FRAMES_PER_MS) {
            val bend = min(1.0, (release - 80 * FRAMES_PER_MS) / (135.0 * FRAMES_PER_MS))
            fade *= 1.0 + tailBend * bend
        }
        val until = nextAttack - age
        if (until <= 0L) {
            id = 0
            return 0.0
        }
        if (until < transitionFrames) {
            val x = until.toDouble() / transitionFrames
            // Smoothly damp over the first 33 ms and retain a quiet residual
            // until the next note. No gain step at the boundary or on seek.
            val t = ((x - .5) * 2.0).coerceAtLeast(0.0)
            fade *= .04 * x + .96 * t * t * (3 - 2 * t)
        }
        if (release >= 0 && ++release == TAIL_FRAMES) id = 0
        val measured = profile
        val gain: Double
        val tone = if (measured == null) {
            gain = swellAt(held)
            reed.process(Waves.read(table, phase)) * gain
        } else {
            while (stage < measured.frames.lastIndex && held >= measured.frames[stage + 1]) stage++
            val dynamics = strength * attackCorrection(held, sustain, strength)
            gain = min(1.0, held / (60.0 * FRAMES_PER_MS)) * .12 * dynamics
            measured.sample(stage, held, phase) * dynamics
        }
        val air = breath.process(noise[noiseIndex])
        if (++noiseIndex == RATE) noiseIndex = 0
        val depth = min(1.0, age / (RATE * .4)) * VIBRATO_CENTS
        val x = Waves.read(Waves.sine, vibrato) * depth * LN2_PER_CENT
        // exp(x) to third order, |x| <= 0.00185.
        phase += increment * (1 + x * (1 + x * (.5 + x / 6)))
        if (phase >= SIZE) phase -= SIZE
        vibrato += VIBRATO_STEP
        if (vibrato >= SIZE) vibrato -= SIZE
        age++
        return (tone + air * gain) * fade
    }

    companion object {
        private const val VIBRATO_STEP = 5.1 * SIZE / RATE
        private const val LN2_PER_CENT = .6931471805599453 / 1200
    }
}

/** Exponential soft knee, constant dB slope above it and Web Audio makeup gain. */
private class Compressor {
    private val threshold = 10.0.pow(-18.0 / 20)
    private val end = 10.0.pow((-18.0 + 15) / 20)
    private val slope = 1.0 / 5
    private val attack = 1 - exp(-32.0 / (.003 * RATE))
    private val release = 1 - exp(-32.0 / (.120 * RATE))
    private val delay = DoubleArray(LOOKAHEAD)
    private var cursor = 0
    private var peak = 0.0
    private var gain = 1.0
    private val k: Double
    private val kneeEnd: Double
    private val makeup: Double

    init {
        // Match the derivative in log space at threshold + knee.
        var lo = .001
        var hi = 100.0
        repeat(24) {
            val mid = (lo + hi) / 2
            val derivative = end * exp(-mid * (end - threshold)) / knee(end, mid)
            if (derivative > slope) lo = mid else hi = mid
        }
        k = hi
        kneeEnd = knee(end, k)
        makeup = reduction(1.0).pow(-.6)
    }

    private fun knee(x: Double, shape: Double) = threshold + (1 - exp(-shape * (x - threshold))) / shape
    private fun reduction(x: Double) = when {
        x <= threshold -> 1.0
        x < end -> knee(x, k) / x
        else -> kneeEnd * (x / end).pow(slope) / x
    }

    fun process(input: Double): Double {
        val delayed = delay[cursor]
        delay[cursor] = input
        peak = max(peak, abs(input))
        // Hold peaks in short windows so the gain does not follow individual cycles.
        if (++cursor == LOOKAHEAD) cursor = 0
        if (cursor % 32 == 0) {
            val target = reduction(peak)
            val rate = if (target < gain) attack else release
            gain += (target - gain) * rate
            peak = 0.0
        }
        val y = delayed * gain * makeup
        // Leave normal levels untouched, round extreme coherent sums before PCM16 conversion.
        return if (abs(y) <= .9) y else sign(y) * (.9 + .099 * tanh((abs(y) - .9) / .099))
    }
}

/** Single rendering thread. Handles identify individual notes, including repeated pitches. */
internal class MelodicaAudioEngine(seed: Int = System.nanoTime().toInt()) {
    private val voices = Array(32) { Voice() }
    private val compressor = Compressor()
    private val noise = DoubleArray(RATE)
    private var serial = 0L
    var active = 0
        private set
    private var level = 1.0
    private val smoothing = 1 - exp(-1 / (.015 * RATE))
    var volume = 1.0
        set(value) {
            require(value in 0.0..1.0)
            field = value
        }

    init {
        ReedProfile.forPitch(60) // Initialize the shared tables before rendering.
        var bits = if (seed == 0) 1 else seed
        for (i in noise.indices) {
            bits = bits xor (bits shl 13)
            bits = bits xor (bits ushr 17)
            bits = bits xor (bits shl 5)
            noise[i] = ((bits.toLong() and 0xffffffffL) / 2147483648.0 - 1) * .018
        }
    }

    @JvmOverloads
    fun noteOn(midi: Int, elapsed: Long = 0, hold: Long = Long.MAX_VALUE, gapFrames: Long = Long.MAX_VALUE): Long {
        require(midi in 0..127 && elapsed >= 0 && hold > 0)
        nextVoice().start(++serial, midi, elapsed, hold, gapFrames)
        return serial
    }

    fun resumeTail(midi: Int, held: Long, released: Int, gapFrames: Long = Long.MAX_VALUE) {
        val voice = nextVoice()
        voice.start(++serial, midi, held, 0, gapFrames)
        voice.resumeTail(released)
    }

    private fun nextVoice(): Voice {
        // At capacity recycle the oldest handle, never another note of the same pitch by mistake.
        val index = if (active < voices.size) active++ else {
            var oldest = 0
            for (i in 1 until active) if (voices[i].id < voices[oldest].id) oldest = i
            oldest
        }
        return voices[index]
    }

    fun noteOff(handle: Long) {
        for (i in 0 until active) if (voices[i].id == handle) {
            voices[i].off()
            return
        }
    }

    fun sample(): Double {
        var mix = 0.0
        var i = 0
        while (i < active) {
            val voice = voices[i]
            mix += voice.sample(noise)
            if (voice.id == 0L) {
                voices[i] = voices[--active]
                voices[active] = voice
            } else i++
        }
        level += (volume - level) * smoothing
        return compressor.process(mix * .65 * level)
    }
}

