package com.huanhren.deltaharmonica.overlay

import android.app.Service
import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.huanhren.deltaharmonica.DeltaHarmonicaApp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.NoteAction
import com.huanhren.deltaharmonica.input.DisplaySnapshot
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.CalibrationPanelFrame
import com.huanhren.deltaharmonica.ui.StudioAppearance
import com.huanhren.deltaharmonica.ui.withStudioLocale
import kotlinx.coroutines.*

enum class OverlayTestState { READY, HIDING_OVERLAYS, DISPATCHING, GESTURE_COMPLETED, GESTURE_CANCELLED, FAILED, RESTORING_OVERLAYS }

class CalibrationOverlayService : Service() {
    companion object {
        const val ACTION_START_PLAYBACK = "com.huanhren.deltaharmonica.START_PLAYBACK"
        const val ACTION_SHOW_PLAYER = "com.huanhren.deltaharmonica.SHOW_PLAYER"
        const val ACTION_SHOW_CALIBRATION = "com.huanhren.deltaharmonica.SHOW_CALIBRATION"
    }

    internal val windows = OverlayWindows(this)
    internal val editorController = OverlayCalibrationEditor(this)
    internal val touchController = OverlayTouchController(this)
    internal val coordinator = OverlayPlaybackCoordinator(this)
    internal val recovery = OverlayRecovery(this)
    internal val sessions get() = app.playback
    internal val app get() = application as DeltaHarmonicaApp
    internal val anchorStore by lazy { OverlayAnchorStore(getSharedPreferences("overlay_ui", MODE_PRIVATE)) }
    internal var gamePanel: GamePlayerPanel? = null
    internal var gameDisplay: ScreenSize? = null
    internal var calibrationPanel: GameCalibrationPanel? = null
    internal var calibrationAnchor: NormalizedPoint? = null
    internal var calibrationStylePending = false
    internal var calibrationNotice = ""
    internal var calibrationResult = ""
    internal var calibrationTesting = false
    internal var activePanelDrag: OverlayDrag? = null
    internal var sessionMusicView: View? = null
    internal var closeAfterPlayback = false
    internal var gamePanelJob: Job? = null
    internal var calibrationStatusJob: Job? = null
    internal var openAsPlayer = false
    internal var attachedLayout: InstrumentLayout? = null

    internal fun overlayStyle(appearance: StudioAppearance = app.preferences.appearance.value) =
        OverlayStyle(withStudioLocale(), appearance)

    internal fun overlayText(id: Int) = withStudioLocale().getString(id)

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal lateinit var wm: WindowManager
    internal lateinit var displayManager: DisplayManager
    internal var panel: View? = null
    internal var loadingPanel = false
    internal var startAfterLoad = false
    internal var loadingPlayback: PreparedPlayback? = null
    internal data class Marker(val view: TextView, val params: WindowManager.LayoutParams)
    internal var markersNeedOrdering = false
    internal var layout: InstrumentLayout? = null
    internal var snapshot: DisplaySnapshot? = null
    internal var selected: String? = null
    internal var shown = true
    internal var dirty = false
    internal var saving = false
    internal var testJob: Job? = null
    internal val focus = OverlayFocusMonitor()
    internal enum class PlaybackEnvironmentAbort(val message: String) {
        OVERLAY_CLOSED("悬浮服务已结束"),
        DISPLAY_CHANGED("屏幕或校准环境已变化"),
        BACKEND_UNAVAILABLE("输入后端状态已变化"),
        SCREEN_OFF("屏幕已关闭"),
        SCREEN_LOCKED("屏幕已锁定"),
        OVERLAY_PERMISSION_LOST("悬浮窗权限已失效"),
        GAME_FOCUS_LOST("已失去游戏焦点"),
        GAME_FOCUS_STALE("游戏焦点观测已过期"),
        GAME_WINDOW_CHANGED("游戏窗口已重建"),
        RESUME_STATE_CHANGED("恢复演奏前音区或半音状态已变化"),
    }
    internal var playbackSession: PlaybackSessionManager.Session? = null
    internal var playbackRunner: PlaybackRunner? = null
    internal var playbackDisplayInvalidated = false
    internal var stopView: View? = null
    internal var destroyed = false
    internal var panelAttached = false
    internal var panelParams: WindowManager.LayoutParams? = null
    internal var runtimeState: InstrumentRuntimeState
        get() = sessions.runtimeState.value
        set(value) { sessions.runtimeState.value = value }
    internal var controlsCalibrated = false
    internal val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = checkDisplay()
        override fun onDisplayChanged(displayId: Int) = checkDisplay()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        displayManager = getSystemService(DisplayManager::class.java)
        displayManager.registerDisplayListener(listener, null)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        checkDisplay()
        gamePanel?.updateStyle(overlayStyle())
        if (activePanelDrag != null && calibrationPanel != null) calibrationStylePending = true
        else calibrationPanel?.updateStyle(overlayStyle())
        if (!calibrationTesting) editorController.refreshMarkers()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val starting = intent?.action == ACTION_START_PLAYBACK
        if (starting && sessions.pending == null && sessions.progress.value.stopped) {
            if (panel == null && !loadingPanel) stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            if (playbackSession == null) coordinator.rejectPendingStart("悬浮窗权限不可用，请在系统设置中开启")
            stopSelf()
            return START_NOT_STICKY
        }
        val requestedPlayer = starting || intent?.action == ACTION_SHOW_PLAYER
        if (saving || testJob?.isActive == true || playbackSession != null) {
            if (starting && playbackSession == null && sessions.pending != null) {
                coordinator.rejectPendingStart(overlayText(R.string.game_cal_busy))
            }
            return START_NOT_STICKY
        }
        if (dirty && requestedPlayer) {
            editorController.setCalibrationNotice(R.string.game_cal_save_before_player)
            if (starting) coordinator.rejectPendingStart(calibrationNotice)
            return START_NOT_STICKY
        }
        if (loadingPanel) {
            if (starting) { startAfterLoad = true; openAsPlayer = true; loadingPlayback = sessions.pending }
            return START_NOT_STICKY
        }
        loadingPanel = true
        startAfterLoad = starting
        if (starting) loadingPlayback = sessions.pending
        openAsPlayer = requestedPlayer
        scope.launch {
            try {
                // Reload persisted coordinates when returning from an in-app calibration.
                val saved = if (dirty) attachedLayout else app.layouts.load()
                if (!dirty) {
                    attachedLayout = saved
                    layout = saved ?: DefaultLayouts.create()
                }
                val existing = panel
                if (existing == null || openAsPlayer != (gamePanel != null)) {
                    recovery.detachPanel()
                    if (openAsPlayer) windows.showGamePanel() else editorController.showPanel()
                } else {
                    gamePanel?.refresh()
                    editorController.updateCalibrationPanel()
                }
                checkDisplay()
                if (startAfterLoad) { startAfterLoad = false; loadingPlayback = null; coordinator.armPlayback() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (startAfterLoad || starting) coordinator.rejectPendingStart("悬浮窗无法打开：${e.localizedMessage}")
                Toast.makeText(this@CalibrationOverlayService, "悬浮窗无法打开：${e.localizedMessage}", Toast.LENGTH_LONG).show()
                stopSelf()
            } finally { loadingPanel = false; loadingPlayback = null }
        }
        return START_NOT_STICKY
    }

    internal fun checkDisplay() {
        if (panel == null) return
        val next = displaySnapshot(this)
        if (playbackRunner != null) {
            if (snapshot != next) playbackDisplayInvalidated = true
            return
        }
        if (testJob?.isActive == true) {
            if (snapshot != next) testJob?.cancel(CancellationException("屏幕环境已改变"))
            return
        }
        val displayChanged = snapshot != next
        gamePanel?.let { game ->
            snapshot = next
            windows.updateGameDisplay(next, game, displayChanged)
            return
        }
        if (displayChanged) activePanelDrag = null
        if (displayChanged && calibrationStylePending) {
            calibrationStylePending = false
            calibrationPanel?.updateStyle(overlayStyle())
        }
        editorController.acceptCalibrationDisplay(next)
    }

    override fun onDestroy() {
        try { recovery.release() } finally { super.onDestroy() }
    }
}
