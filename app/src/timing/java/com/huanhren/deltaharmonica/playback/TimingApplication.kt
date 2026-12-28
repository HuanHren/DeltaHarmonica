package com.huanhren.deltaharmonica.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.huanhren.deltaharmonica.DeltaHarmonicaApp
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

class TimingApplication : DeltaHarmonicaApp() {
    override fun onCreate() {
        super.onCreate()
        PerformanceProbe.observer = Recorder(filesDir.resolve("timing"))
        Log.i(TAG, "Timing observer ready")
    }
}

private const val TAG = "DeltaTiming"
private const val MARK_FRAME = 14400
private const val MARK_LENGTH = 2400

// A short, windowed frequency sweep can be localized in the internal recording.
internal fun syncBuffer(): ShortArray = ShortArray(RATE * 3 / 4) { frame ->
    val i = frame - MARK_FRAME
    if (i !in 0 until MARK_LENGTH) 0 else {
        val t = i.toDouble() / RATE
        val envelope = sin(PI * i / MARK_LENGTH)
        (3000 * envelope * envelope * sin(2 * PI * (1200 * t + 30000 * t * t))).toInt().toShort()
    }
}

private class Anchors {
    private val timestamp = AudioTimestamp()
    val points = mutableListOf<Pair<Long, Long>>()
    fun sample(track: AudioTrack) {
        if (track.getTimestamp(timestamp) && timestamp.framePosition > 0 &&
            timestamp.framePosition > (points.lastOrNull()?.first ?: 0L)) {
            points.add(timestamp.framePosition to timestamp.nanoTime)
        }
    }
}

private suspend fun marker(anchors: Anchors) = withContext(Dispatchers.IO) {
    val data = syncBuffer()
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build()
    try {
        check(track.write(data, 0, data.size) == data.size)
        track.play()
        repeat(28) {
            delay(25)
            anchors.sample(track)
        }
    } finally {
        track.release()
    }
}

private class Recorder(private val folder: File) : PerformanceProbe {
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun save(kind: String, anchors: Anchors, meta: String, rows: (Appendable) -> Unit) {
        val name = "$kind-${System.currentTimeMillis()}-${UUID.randomUUID()}"
        writer.launch {
            try {
                folder.mkdirs()
                val tmp = folder.resolve("$name.tmp")
                tmp.bufferedWriter().use { out ->
                    out.appendLine("# $meta rate=$RATE timestampClock=MONOTONIC")
                    for ((frame, ns) in anchors.points) out.appendLine("# anchor $frame $ns")
                    rows(out)
                }
                check(tmp.renameTo(folder.resolve("$name.csv")))
                Log.i(TAG, "Saved $name anchors=${anchors.points.size}")
            } catch (e: Exception) {
                Log.e(TAG, "Cannot save timing data", e)
            }
        }
    }

    override suspend fun game(plan: PlaybackPlan, speed: Double, backend: String): GameTrace {
        val trace = RootRows()
        val anchors = Anchors()
        try {
            marker(anchors)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            anchors.points.clear()
            Log.w(TAG, "Marker unavailable", e)
        }
        val clock = "uptimeMs=${SystemClock.uptimeMillis()} monotonicNs=${System.nanoTime()} elapsedMs=${SystemClock.elapsedRealtime()}"
        return object : GameTrace {
            override fun receipt(source: Int, down: Long?, up: Long?, status: String) {
                trace.receipt(source, down, up, status)
            }
            override fun planned(source: Int, plannedMs: Long) { trace.planned(source, plannedMs) }
            override fun finish() {
                save("game", anchors, "backend=$backend speed=$speed markerFrame=$MARK_FRAME $clock " +
                    "skipSemitone=${plan.skipSemitone} preRollMs=${plan.rootPreRollMs} marginMs=${plan.rootTiming?.dispatchMarginMs}") { out ->
                    trace.write(out, plan.events)
                }
            }
        }
    }

    override fun preview(score: PreviewScore, start: Long, end: Long, speed: Int): PreviewTrace {
        val anchors = Anchors()
        return object : PreviewTrace {
            override fun sample(track: AudioTrack) { anchors.sample(track) }
            override fun finish(head: Long, underruns: Int) {
                save("preview", anchors, "speed=${PlaybackSpeed.value(speed)} startMs=$start endMs=$end " +
                    "headFrames=$head underruns=$underruns skipSemitone=${score.plan.skipSemitone} " +
                    "performance=${score.simulation != null} root=${score.simulation?.root} preRollMs=${score.plan.rootPreRollMs} " +
                    "marginMs=${score.plan.rootTiming?.dispatchMarginMs} assumed=${score.assumedSetup}") { out ->
                    out.appendLine("event,scoreMs,scoreHoldMs,firstFrame,releaseFrame,reached")
                    val step = score.renderStep(speed)
                    fun frame(ms: Long) = ((ms - start) * CLOCK + step - 1) / step + LOOKAHEAD
                    for (item in score.timeline) {
                        val n = item.event
                        val source = score.script.events[item.sourceIndex]
                        val until = minOf(end, n.startTimeMs + n.durationMs)
                        val from = maxOf(start, n.startTimeMs)
                        if (until <= from) continue
                        val first = frame(from)
                        out.appendLine("${item.sourceIndex + 1},${source.startTimeMs},${source.durationMs},$first,${frame(until)},${first < head}")
                    }
                }
            }
        }
    }
}

internal class RootRows {
    private data class Receipt(val begin: Long?, val end: Long?, val status: String)
    private val receipts = mutableMapOf<Int, Receipt>()
    private val deadlines = mutableMapOf<Int, Long>()
    fun receipt(index: Int, begin: Long?, end: Long?, status: String) {
        receipts[index] = Receipt(begin, end, status)
    }
    fun planned(index: Int, time: Long) { deadlines[index] = time }

    fun write(out: Appendable, events: List<PlannedEvent>) {
        out.appendLine("event,scoreMs,scoreHoldMs,key,region,semitone,regionSwitch,semitoneSwitch,requestedMs,predictedMs,plannedHoldMs,deadlineUptimeMs,downUptimeMs,upUptimeMs,holdMs,lateMs,submitMs,callbackMs,status")
        for (item in events) {
            val n = item.event
            val id = item.sourceIndex
            val receipt = receipts[id]
            val access = receipt?.status?.startsWith("ACCESS_") == true
            val down = receipt?.begin.takeUnless { access }
            val up = receipt?.end.takeUnless { access }
            val deadline = deadlines[id]
            val hold = if (down != null && up != null) up - down else null
            val late = if (down != null && deadline != null) down - deadline else null
            out.appendLine(listOf(id + 1, n.startTimeMs, n.durationMs, n.noteKeyId, n.pitchRegion,
                n.semitoneEnabled, item.regionSwitch, item.semitoneSwitch, item.requestedStartMs,
                item.predictedStartMs, item.predictedEndMs - item.predictedStartMs, deadline, down, up,
                hold, late, receipt?.begin.takeIf { access }, receipt?.end.takeIf { access },
                receipt?.status ?: "NO_RECEIPT").joinToString(",") { it?.toString().orEmpty() })
        }
    }
}
