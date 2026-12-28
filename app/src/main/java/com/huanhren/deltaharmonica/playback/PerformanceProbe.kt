package com.huanhren.deltaharmonica.playback

import android.media.AudioTrack

/** Only the dedicated timing APK installs an observer. */
internal interface PerformanceProbe {
    suspend fun game(plan: PlaybackPlan, speed: Double, backend: String): GameTrace
    fun preview(score: PreviewScore, start: Long, end: Long, speed: Int): PreviewTrace

    companion object {
        @Volatile var observer: PerformanceProbe? = null
    }
}

internal interface GameTrace {
    fun receipt(source: Int, down: Long?, up: Long?, status: String)
    fun planned(source: Int, plannedMs: Long)
    fun finish()
}

internal interface PreviewTrace {
    fun sample(track: AudioTrack)
    fun finish(head: Long, underruns: Int)
}
