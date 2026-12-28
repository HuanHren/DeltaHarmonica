package com.huanhren.deltaharmonica.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface PreviewOutput : AutoCloseable {
    val startupFrames: Int get() = 960
    val head: Long
    fun write(pcm: ShortArray, offset: Int, size: Int): Int
    fun start(short: Boolean)
}

internal class Speaker : PreviewOutput {
    internal val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(4096, AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT)))
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .setTransferMode(AudioTrack.MODE_STREAM).build()
    init {
        // Keep short selections below a single hardware buffer playable too.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try { track.setStartThresholdInFrames(1) } catch (e: Exception) { track.release(); throw e }
        }
    }
    override val startupFrames = if (android.os.Build.VERSION.SDK_INT < 31) track.bufferSizeInFrames else 960
    val underruns get() = track.underrunCount
    private var wraps = 0L
    private var last = 0L
    override val head: Long get() {
        val raw = track.playbackHeadPosition.toLong() and 0xffffffffL
        if (last - raw > Int.MAX_VALUE) wraps += 1L shl 32
        last = raw
        return wraps + raw
    }
    override fun start(short: Boolean) {
        track.play()
        // Before API 31 a short stream may never reach the platform startup threshold.
        if (short && android.os.Build.VERSION.SDK_INT < 31) {
            val padding = ShortArray(track.bufferSizeInFrames)
            track.write(padding, 0, padding.size, AudioTrack.WRITE_NON_BLOCKING)
        }
    }
    private var written = 0L
    override fun write(pcm: ShortArray, offset: Int, size: Int): Int {
        val count = track.write(pcm, offset, size, AudioTrack.WRITE_NON_BLOCKING)
        if (count > 0) written += count
        return count
    }
    override fun close() {
        try {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING && head < written) {
                    // Fade the queued samples on cancellation (seek, pause, stop, speed edit).
                    for (step in 3 downTo 0) {
                        track.setVolume(step / 4f)
                        android.os.SystemClock.sleep(2)
                    }
                }
                track.pause()
                track.flush()
            }
        } finally { track.release() }
    }
}

internal enum class PreviewMode { IDLE, PLAYING, PAUSED }
internal data class PreviewState(
    val score: PreviewScore? = null,
    val position: Long = 0,
    val start: Long = 0,
    val end: Long = score?.duration ?: 0,
    val mode: PreviewMode = PreviewMode.IDLE,
    val spectrum: Spectrum = Spectrum(),
    val failed: Boolean = false,
    val tailFrame: Int = -1,
)

/** Owned by the workspace, never by a composable. A seek or speed edit discards queued old audio. */
internal class PreviewPlayer(
    private val output: () -> PreviewOutput = { Speaker() },
    dispatcher: CoroutineDispatcher? = null,
) {
    private val audioThread = if (dispatcher != null) null else
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                task.run()
            }, "Melodica-PCM")
        }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + (dispatcher ?: requireNotNull(audioThread)))
    private val speakerLock = Mutex()
    private val mutable = MutableStateFlow(PreviewState())
    val state = mutable.asStateFlow()
    private var step = PlaybackSpeed.NORMAL
    private var worker: Job? = null
    private var epoch = 0L

    @Synchronized fun load(score: PreviewScore?, speed: Double) {
        step = PlaybackSpeed.step(speed)
        val prior = state.value
        val old = prior.score
        if (old?.simulation != null && score?.simulation != null && old.script === score.script &&
            old.timeline.size == score.timeline.size && old.timeline.first().sourceIndex == score.timeline.first().sourceIndex) {
            val start = old.remap(prior.start, score)
            val end = old.remap(prior.end, score)
            if (end > start) {
                replace(prior.copy(score = score, position = old.remap(prior.position, score),
                    start = start, end = end, spectrum = Spectrum(), failed = false))
                return
            }
        }
        replace(PreviewState(score))
    }
    @Synchronized fun clear() = replace(PreviewState())
    @Synchronized fun release() { clear(); scope.cancel(); audioThread?.close() }
    @Synchronized fun speed(speed: Double) {
        val next = PlaybackSpeed.step(speed)
        if (next == step) return
        step = next
        if (state.value.mode == PreviewMode.PLAYING) replace(state.value)
    }
    @Synchronized fun toggle() {
        val s = state.value
        if (s.score == null) return
        if (s.mode == PreviewMode.PLAYING) pause()
        else replace(s.copy(mode = PreviewMode.PLAYING, failed = false,
            position = if (s.tailFrame >= 0 || s.position in s.start until s.end) s.position else s.start))
    }
    @Synchronized fun pause() {
        val s = state.value
        if (s.mode == PreviewMode.PLAYING) replace(s.copy(mode = PreviewMode.PAUSED))
    }
    @Synchronized fun stop() {
        val s = state.value
        replace(s.copy(mode = PreviewMode.IDLE, position = s.start, spectrum = Spectrum(), failed = false, tailFrame = -1))
    }
    @Synchronized fun seek(ms: Long) {
        val s = state.value
        val position = ms.coerceIn(0, s.score?.duration ?: 0)
        val mode = if (s.mode == PreviewMode.PLAYING && position !in s.start until s.end) PreviewMode.PAUSED else s.mode
        replace(s.copy(position = position, mode = mode, spectrum = Spectrum(), tailFrame = -1))
    }
    @Synchronized fun select(start: Long, end: Long) {
        val s = state.value
        if (start < 0 || end > (s.score?.duration ?: 0) || end <= start) return
        replace(s.copy(start = start, end = end, position = start, mode = PreviewMode.IDLE, spectrum = Spectrum(), tailFrame = -1))
    }

    private fun replace(next: PreviewState) {
        val token = ++epoch
        worker?.cancel()
        worker = null
        mutable.value = next
        if (next.mode != PreviewMode.PLAYING) return
        val speed = step
        worker = scope.launch {
            try {
                speakerLock.withLock {
                    ensureActive()
                    val pcm = ReedPcm(requireNotNull(next.score), next.position, next.end, speed,
                        next.start, next.tailFrame.coerceAtLeast(0))
                    ensureActive()
                    output().use { sink ->
                        val trace = if (sink is Speaker) PerformanceProbe.observer?.preview(
                            requireNotNull(next.score), next.position, next.end, speed
                        ) else null
                        try {
                            stream(sink, pcm, token, trace)
                        } finally {
                            if (trace != null && sink is Speaker) {
                                trace.sample(sink.track)
                                trace.finish(sink.head, sink.underruns)
                            }
                        }
                    }
                }
                synchronized(this@PreviewPlayer) { if (epoch == token) stop() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                synchronized(this@PreviewPlayer) {
                    if (epoch == token) { stop(); mutable.value = state.value.copy(failed = true) }
                }
            }
        }
    }

    private suspend fun stream(sink: PreviewOutput, pcm: ReedPcm, token: Long, trace: PreviewTrace?) {
        val fft = PcmSpectrum()
        val buffer = ShortArray(480)
        var queued = 0L
        var pending = 0
        var offset = 0
        val startup = sink.startupFrames
        var published = 0L
        var stagnant = 0
        var started = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val head = sink.head.coerceIn(published, queued)
            if (head >= pcm.frames) break
            // Publish once per spectrum frame. Faster polling must not continuously invalidate Compose.
            if (head - published >= RATE / 30) {
                stagnant = 0
                if (trace != null && sink is Speaker) trace.sample(sink.track)
                val spectrum = fft.analyze(head)
                synchronized(this) {
                    if (epoch != token) return
                    mutable.value = state.value.copy(position = pcm.position(head), spectrum = spectrum,
                        tailFrame = pcm.tailFrame(head))
                }
                published = head
            }
            if (queued < pcm.frames && (!started || queued - head < 4096)) {
                if (pending == 0) {
                    pending = pcm.render(buffer, queued)
                    offset = 0
                }
                val accepted = sink.write(buffer, offset, pending)
                check(accepted in 0..pending)
                if (accepted > 0) {
                    fft.written(buffer, accepted, queued, offset)
                    offset += accepted
                    queued += accepted
                    pending -= accepted
                    if (!started && (queued >= startup || queued == pcm.frames)) {
                        sink.start(queued == pcm.frames)
                        started = true
                    }
                    continue
                }
            }
            check(++stagnant < 1250) { "Audio output stalled" }
            // The production executor owns its thread. Avoid scheduling a continuation at every poll.
            if (audioThread != null) Thread.sleep(4) else delay(4)
        }
    }
}
