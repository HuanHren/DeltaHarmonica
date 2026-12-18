package com.huanhren.deltaharmonica.overlay

import android.os.SystemClock
import com.huanhren.deltaharmonica.input.AccessibilityBackend
import com.huanhren.deltaharmonica.input.FocusedWindow
import com.huanhren.deltaharmonica.input.RootBackend
import com.huanhren.deltaharmonica.playback.PlaybackInput
import kotlinx.coroutines.*

/** Each observer writes to its own generation so a late result cannot overwrite a newer session. */
internal class OverlayFocusMonitor {
    private class Sample {
        @Volatile var value = FocusedWindow.Observation()
    }
    @Volatile private var current = Sample()
    private var polling: Job? = null
    val observation get() = current.value
    fun fresh() = observation.freshGame(SystemClock.elapsedRealtime())

    fun start(scope: CoroutineScope, input: PlaybackInput, root: RootBackend, accessibility: AccessibilityBackend) {
        stop()
        val sample = current
        val dispatcher = if (input == PlaybackInput.ROOT) Dispatchers.Default else Dispatchers.Main.immediate
        polling = scope.launch(dispatcher) {
            while (isActive) {
                sample.value = if (input == PlaybackInput.ROOT) {
                    val probe = root.observeFocusedWindow(invalidateAuthorizationOnTimeout = sample.value.window == null)
                    ensureActive()
                    sample.value.updateRoot(probe, SystemClock.elapsedRealtime())
                } else FocusedWindow.Observation(accessibility.focusedPackage(), observedAtMs = SystemClock.elapsedRealtime())
                delay(100)
            }
        }
    }

    fun stop() {
        polling?.cancel()
        polling = null
        current = Sample()
    }
}
