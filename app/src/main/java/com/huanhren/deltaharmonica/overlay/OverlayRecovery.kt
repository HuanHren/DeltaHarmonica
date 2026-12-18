package com.huanhren.deltaharmonica.overlay

import android.app.Service
import android.util.Log
import android.view.View
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import kotlinx.coroutines.*

internal class OverlayRecovery(private val host: CalibrationOverlayService) {
    fun detachPanel() {
        with(host) {
            gamePanelJob?.cancel()
            gamePanelJob = null
            calibrationStatusJob?.cancel()
            calibrationStatusJob = null
            windows.cancelGameMotion()
            windows.cancelCalibrationMotion()
            gameDisplay = null
            activePanelDrag = null
            gamePanel?.dispose()
            gamePanel = null
            calibrationPanel = null
            calibrationAnchor = null
            calibrationNotice = ""
            calibrationResult = ""
            calibrationStylePending = false
            editorController.removeMarkers()
            panel?.let { if (panelAttached) wm.removeViewImmediate(it) }
            panelAttached = false
            panel = null
        }
    }

    fun release() {
        with(host) {
            if (destroyed) return
            destroyed = true
            playbackSession?.let {
                Log.w("DeltaPlayback", "overlay service destroyed during session")
                sessions.stopPlayback(it, PlaybackStopOrigin.OVERLAY_CLOSED)
            }
            loadingPlayback?.let { prepared ->
                if (sessions.pending === prepared) coordinator.rejectPendingStart(overlayText(R.string.overlay_interrupted))
            }
            scope.cancel()
            val _ = runCatching { gamePanel?.releaseMusicKeyboard() }
            val _ = runCatching { windows.removeSessionMusic() }
            val _ = runCatching { windows.cancelGameMotion() }
            val _ = runCatching { windows.cancelCalibrationMotion() }
            focus.stop()
            stopView?.let { val _ = runCatching { wm.removeViewImmediate(it) } }
            stopView = null
            displayManager.unregisterDisplayListener(listener)
            val _ = runCatching { editorController.removeMarkers() }
            panel?.let { if (panelAttached) { val _ = runCatching { wm.removeViewImmediate(it) } } }; panelAttached = false; panel = null
            gamePanel?.dispose()

        }
    }
}
