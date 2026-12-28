package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.overlay.CalibrationOverlayService.PlaybackEnvironmentAbort
import android.app.Service
import kotlinx.coroutines.flow.combine
import android.util.Log
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Toast
import com.huanhren.deltaharmonica.DeltaHarmonicaApp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.TapResult
import com.huanhren.deltaharmonica.input.NoteAction
import com.huanhren.deltaharmonica.input.NoteActionType
import com.huanhren.deltaharmonica.input.NoteActionState
import com.huanhren.deltaharmonica.input.FocusedWindow
import com.huanhren.deltaharmonica.input.RootGestureConnection
import com.huanhren.deltaharmonica.input.RootSequencePlanner
import com.huanhren.deltaharmonica.input.RootTouchOutcome
import com.huanhren.deltaharmonica.input.RootCleanup
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.withStudioLocale
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal class OverlayPlaybackCoordinator(private val host: CalibrationOverlayService) {
    private var armJob: Job? = null

    fun rejectPendingStart(message: String) {
        with(host) {
            if (sessions.pending == null && sessions.progress.value.stopped) return
            sessions.pending = null
            sessions.progress.value = sessions.progress.value.copy(state = message, phase = PlaybackStatus.FAILED)
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun armPlayback() {
        with(host) {
            if (playbackSession != null || testJob?.isActive == true) return
            gamePanel?.prepareForPlayback()
            val prepared=sessions.pending
            if (prepared == null && sessions.progress.value.stopped) return
            if (prepared == null || !prepared.plan.isPlayableSelection(prepared.count)) {
                rejectPendingStart("脚本或播放范围无效，请重新检查")
                return
            }
            if (!sessions.controlsConfirmed) {
                rejectPendingStart("请先确认控制点已校准")
                return
            }
            val owner = sessions.beginSession(prepared.songId) { armJob?.cancel() } ?: return
            playbackSession = owner
            controlsCalibrated=true
            sessions.progress.value=PlaybackProgress.waitingForGame(prepared.plan)
            Log.i("DeltaPlayback", "waiting count=${prepared.plan.events.size}")
            // Always enter the cleanup block, even if STOP or service destruction happens before dispatch.
            armJob=scope.launch(Dispatchers.Main, start=CoroutineStart.ATOMIC) {
                var failure: String? = null
                var cancelled = false
                try {
                    ensureActive()
                    val app = application as DeltaHarmonicaApp
                    val root = app.rootBackend
                    val accessibility = app.accessibilityBackend
                    val preferRoot = root.preferred
                    val input = selectPlaybackInput(preferRoot, { accessibility.status().available }) {
                        sessions.progress.value = sessions.progress.value.copy(state = "正在检查 Root 授权")
                        root.checkAccessForUse().available
                    }
                    ensureActive()
                    if (input == null || root.releaseUncertain) {
                        val reason = if (preferRoot || root.releaseUncertain) root.status().message else accessibility.status().message
                        Log.w("DeltaPlayback", "input unavailable: $reason")
                        failure = reason
                        return@launch
                    }
                    Log.i("DeltaPlayback", "preflight backend=$input requestedRoot=$preferRoot")
                    focus.start(scope, input, root, accessibility)
                    sessions.progress.value=PlaybackProgress.waitingForGame(prepared.plan)
                    val found=GameWindowWaiter.awaitGame(60_000) { focus.fresh() }
                    if (!found) {
                        Log.w("DeltaPlayback", "game focus confirmation timed out")
                        failure = overlayText(R.string.overlay_window_timeout)
                    } else {
                        Log.i("DeltaPlayback", "game window confirmed")
                        touchController.nextFrame()
                        touchController.nextFrame()
                        failure = startPlayback(input, owner)
                    }
                } catch (_: CancellationException) {
                    cancelled = owner.pendingStopOrigin?.userRequested == true
                } catch (e: Exception) {
                    failure = "准备演奏失败：${e.localizedMessage}"
                }
                finally {
                    if (sessions.owns(owner) && owner.runner == null) {
                        if (sessions.pending === prepared) sessions.pending = null
                        focus.stop()
                        playbackSession = null
                        val terminal = sessions.progress.value.copy(
                            state = if (cancelled) overlayText(R.string.overlay_wait_cancelled)
                                else failure ?: overlayText(R.string.overlay_interrupted),
                            phase = if (cancelled) PlaybackStatus.COMPLETED else PlaybackStatus.FAILED,
                            stopped = cancelled,
                        )
                        sessions.finishSession(owner, terminal)
                        if (closeAfterPlayback) stopSelf()
                    }
                }
            }
        }
    }

    fun gameUid(): Int? = with(host) {
        runCatching {
        packageManager.getApplicationInfo(FocusedWindow.GAME_PACKAGE, 0).uid
    }.getOrNull()
    }

    @OptIn(DelicateCoroutinesApi::class)
    suspend fun startPlayback(input: PlaybackInput, owner: PlaybackSessionManager.Session): String? {
        with(host) {
            fun reject(message: String): String {
                Log.w("DeltaPlayback", "preflight rejected: $message")
                return message
            }
            if (saving || dirty || testJob?.isActive == true) return reject("请保存布局并等待当前操作结束")
            val prepared = sessions.pending ?: return reject("请重新选择曲目并开始")
            val draft = layout ?: return reject("布局不可用，请重新打开校准")
            val before = snapshot ?: return reject("屏幕信息不可用，请返回游戏后重试")
            val gameWindow = focus.observation.window
            val app = application as DeltaHarmonicaApp
            val backend = app.accessibilityBackend
            val root = app.rootBackend
            if (root.releaseUncertain) return reject(root.status().message)
            if (input == PlaybackInput.ACCESSIBILITY && prepared.plan.rootTiming != null) {
                return reject("Root 当前不可用。使用无障碍演奏时，请选择无障碍后端并重新预检")
            }
            if (input == PlaybackInput.ROOT && prepared.plan.rootTiming == null) {
                return reject("输入后端已切换到 Root，请重新预检触控时间线")
            }
            if ((input == PlaybackInput.ACCESSIBILITY && !backend.status().available) || !Settings.canDrawOverlays(this)) {
                return reject("请检查输入后端和悬浮窗权限")
            }
            if (!controlsCalibrated || runtimeState.syncStatus != SyncStatus.USER_CONFIRMED || runtimeState.semitoneEnabled == null) {
                return reject("请确认控制点并同步游戏半音状态")
            }
            if (!before.supported || displaySnapshot(this) != before || !OverlayGeometry.compatible(draft, before.size)) {
                return reject("屏幕方向或尺寸不匹配，请重新校准")
            }
            val planningState = runtimeState
            if (prepared.calibratedLayout != draft || planningState.pitchRegion != prepared.region ||
                planningState.semitoneEnabled != prepared.semitone) {
                return reject("校准或游戏状态已变化，请重新预检")
            }
            val fresh = withContext(Dispatchers.Default) {
                try {
                    val plan = PlaybackPlanner.planForPerformance(prepared.script, draft, planningState.pitchRegion, planningState.semitoneEnabled,
                        prepared.start, prepared.count, prepared.speed, combined = prepared.plan.combined,
                        minimumTouchMs = prepared.plan.minimumTouchMs, combinedLeadMs = prepared.plan.combinedLeadMs,
                        gestureOverheadMs = prepared.plan.gestureOverheadMs,
                        rootTiming = prepared.plan.rootTiming, skipSemitone = prepared.plan.skipSemitone,
                        checkActive = { ensureActive() })
                    if (plan.warnings.isEmpty() || (prepared.warningsConfirmed &&
                            prepared.plan.warnings.toHashSet().containsAll(plan.warnings))) plan else null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            if (app.layouts.load() != draft) return reject("校准已更新，请重新打开悬浮窗并预检")
            if (root.releaseUncertain || !Settings.canDrawOverlays(this) || app.model.state.value.testing ||
                (input == PlaybackInput.ACCESSIBILITY && !backend.status().available) ||
                sessions.pending !== prepared || !focus.fresh() ||
                displaySnapshot(this) != before || runtimeState != planningState ||
                (input == PlaybackInput.ROOT && (gameWindow == null || focus.observation.window != gameWindow))) {
                return reject("屏幕或游戏状态已变化，请重新预检")
            }
            if (fresh == null || !fresh.isPlayableSelection(prepared.count) ||
                fresh.adjustedSemitoneNotes != prepared.plan.adjustedSemitoneNotes) {
                return reject("预检未通过，请检查目标、布局和警告")
            }
            val panelView = panel ?: return reject(overlayText(R.string.overlay_interrupted))
            val originalShown = shown
            val appSessionId = java.util.UUID.randomUUID().toString()
            val screenTargets = OverlayGeometry.protectedTouchPoints(draft.targets.map { Coordinates.toScreen(it.position, before.size) })
            val sessionInsets = windows.readGameInsets()
            val runner = PlaybackRunner(android.os.SystemClock::uptimeMillis)
            if (!sessions.attachRunner(owner, runner)) return overlayText(R.string.overlay_interrupted)
            playbackRunner = runner
            playbackDisplayInvalidated = false
            Log.i("DeltaPlayback", "session start count=${fresh.events.size} combined=${fresh.combined}")
            sessions.progress.value = PlaybackProgress(fresh.events.size, state = "正在隐藏悬浮层",
                phase = PlaybackStatus.CHECKING, durationMs = fresh.estimatedTotalMs)
            sessions.clearTimings()
            sessions.pending = null
            testJob = scope.launch(Dispatchers.Main, start = CoroutineStart.ATOMIC) {
                var outcome: PlaybackResult? = null
                var measurement: GameTrace? = null
                var sessionStartMs=0L
                var clockJob: Job? = null
                var sessionBar: GameSessionBar? = null
                var sessionParams: WindowManager.LayoutParams? = null
                var compactOrigin: ScreenPoint? = null
                var expandedOrigin: ScreenPoint? = null
                var accessibilityGestureActive = false
                var resumingControls = false
                var pausedState: InstrumentRuntimeState? = null
                var resumeConfirmedUntil = -1L
                var queuedTrack: String? = null
                var touch: RootGestureConnection? = null
                var rootSessionId: String? = null
                var sessionId = appSessionId
                var executionFailure: String? = null
                var playbackStartedAtMs: Long? = null
                var noteDownReceipts = 0
                var noteUpReceipts = 0
                val rootMetrics = fresh.rootTiming?.let { RootPlaybackMetrics(it.maxDownLatenessMs) }
                val traceTouches = Log.isLoggable("DeltaRootTrace", Log.DEBUG)

                fun canInteractWithSessionMusic(): Boolean {
                    if (!sessions.owns(owner) || resumingControls || accessibilityGestureActive) return false
                    return when (sessions.progress.value.phase) {
                        PlaybackStatus.PAUSED -> true
                        PlaybackStatus.PLAYING -> touch != null && root.status().available
                        else -> false
                    }
                }

                fun updateSessionBar() {
                    sessionBar?.update(sessions.progress.value,
                        canExpand = expandedOrigin != null && !resumingControls && sessionMusicView == null,
                        canPause = !accessibilityGestureActive && !resumingControls,
                        canUseMusic = canInteractWithSessionMusic())
                }

                fun resizeSessionBar(expand: Boolean) {
                    val bar = sessionBar ?: return
                    val lp = sessionParams ?: return
                    val origin = (if (expand) expandedOrigin else compactOrigin) ?: return
                    lp.width = if (expand) bar.expandedWidth else bar.compactWidth
                    lp.height = if (expand) bar.expandedHeight else bar.compactHeight
                    lp.x = origin.x.toInt()
                    lp.y = origin.y.toInt()
                    bar.setExpanded(expand)
                    wm.updateViewLayout(bar.view, lp)
                    updateSessionBar()
                }

                fun toggleMusic() {
                    if (sessionMusicView != null) {
                        windows.removeSessionMusic()
                        updateSessionBar()
                        return
                    }
                    val bar = sessionParams ?: return
                    val player = gamePanel ?: return
                    if (!canInteractWithSessionMusic()) return
                    if (sessionBar?.expanded == true) resizeSessionBar(false)
                    val style = overlayStyle()
                    val width = minOf(style.dp(396), sessionInsets.availableWidth(before.size) - style.dp(16))
                    val height = minOf(style.dp(292), sessionInsets.availableHeight(before.size) - style.dp(16))
                    val reserved = OverlayRect(bar.x, bar.y, bar.width, bar.height)
                    val origin = musicWindowOrigin(before.size, width, height, screenTargets, reserved, sessionInsets)
                    if (origin == null) {
                        Toast.makeText(host, overlayText(R.string.game_music_no_space), Toast.LENGTH_SHORT).show()
                        return
                    }
                    val center = player.music()
                    (center.view.parent as? ViewGroup)?.removeView(center.view)
                    val window = LinearLayout(style.context).apply {
                        orientation = LinearLayout.VERTICAL
                        background = style.gamePanelBackground()
                        clipToOutline = true
                        setPadding(style.dp(9), style.dp(5), style.dp(9), style.dp(7))
                        trackRoundedGameTouchRegion { style.gamePanelRadius() }
                    }
                    val actions = LinearLayout(style.context).apply { gravity = Gravity.CENTER_VERTICAL }
                    val volume = style.text("", 12f, strong = true).apply {
                        gravity = Gravity.CENTER
                        fontFeatureSettings = "'tnum'"
                        setPadding(style.dp(4), 0, style.dp(4), 0)
                    }
                    fun action(icon: GameOverlayIcon, desc: Int, enabled: Boolean = true, invoke: () -> Unit): View =
                        style.gameIconButton(icon, overlayText(desc), quiet = true, action = invoke).apply {
                            isEnabled = enabled
                        }.also { actions.addView(it, LinearLayout.LayoutParams(0, style.touchSize, 1f)) }
                    fun queueTrack(step: Int) {
                        if (app.model.libraryBusy.value) return
                        queuedTrack = player.adjacentSong(step) ?: return
                        sessions.stopPlayback(owner, PlaybackStopOrigin.TRACK_CHANGE)
                        windows.removeSessionMusic()
                        updateSessionBar()
                    }
                    action(GameOverlayIcon.BACK, R.string.game_music_previous, player.adjacentSong(-1) != null) { queueTrack(-1) }
                    action(GameOverlayIcon.NEXT, R.string.game_music_next, player.adjacentSong(1) != null) { queueTrack(1) }
                    val lower = action(GameOverlayIcon.VOL_DOWN, R.string.game_music_volume_down) { player.mediaVolume.change(-1) }
                    actions.addView(volume, LinearLayout.LayoutParams(-2, -2))
                    val raise = action(GameOverlayIcon.VOL_UP, R.string.game_music_volume_up) { player.mediaVolume.change(1) }
                    player.mediaVolume.bind(volume, lower, raise)
                    action(GameOverlayIcon.CLOSE, R.string.overlay_close) { windows.removeSessionMusic(); updateSessionBar() }
                    window.addView(actions)
                    window.addView(center.view, LinearLayout.LayoutParams(-1, 0, 1f))
                    center.show(duringPlayback = true)
                    val lp = windows.gameParams(width, height).apply { x = origin.x.toInt(); y = origin.y.toInt() }
                    try {
                        wm.addView(window, lp)
                        sessionMusicView = window
                    } catch (failure: RuntimeException) {
                        center.hide()
                        (center.view.parent as? ViewGroup)?.removeView(center.view)
                        Log.w("DeltaPlayback", "could not open music center", failure)
                        return
                    }
                    window.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                        val location = IntArray(2)
                        view.getLocationOnScreen(location)
                        val actual = OverlayRect(location[0], location[1], view.width, view.height)
                        if (view === sessionMusicView && (actual.overlaps(reserved) || screenTargets.any(actual::contains))) {
                            windows.removeSessionMusic()
                            updateSessionBar()
                        }
                    }
                    updateSessionBar()
                }

                suspend fun verifySessionWindow() {
                    touchController.nextFrame()
                    touchController.nextFrame()
                    val controls = stopView ?: error("演奏控制窗口不可用")
                    check(controls.width > 0 && controls.height > 0) { "演奏控制窗口不可用" }
                    val location = IntArray(2)
                    controls.getLocationOnScreen(location)
                    check(screenTargets.none { point ->
                        point.x >= location[0] && point.x < location[0] + controls.width &&
                            point.y >= location[1] && point.y < location[1] + controls.height
                    }) { "演奏控制窗口覆盖目标，请调整校准位置" }
                }
                var currentSourceIndex: Int? = null
                var overlayRestored=false
                var environmentAbort: PlaybackEnvironmentAbort? = null
                var environmentAbortAtMs: Long? = null
                var coroutineCancelled = false
                var failedRootReceipt: Pair<Int, String>? = null
                fun recordEnvironmentAbort(reason: PlaybackEnvironmentAbort) {
                    if (environmentAbort != null) return
                    environmentAbort = reason
                    environmentAbortAtMs = android.os.SystemClock.uptimeMillis()
                    runner.requestStop(PlaybackStopOrigin.ENVIRONMENT_CHANGED)
                    Log.w("DeltaPlayback", "session=$sessionId environmentAbort=$reason")
                }
                fun environmentValid(): Boolean {
                    val focus = focus.observation
                    val reason = when {
                        destroyed -> PlaybackEnvironmentAbort.OVERLAY_CLOSED
                        playbackDisplayInvalidated || displaySnapshot(host) != before -> PlaybackEnvironmentAbort.DISPLAY_CHANGED
                        !(if (touch != null) root.status().available else backend.status().available) -> PlaybackEnvironmentAbort.BACKEND_UNAVAILABLE
                        !getSystemService(android.os.PowerManager::class.java).isInteractive -> PlaybackEnvironmentAbort.SCREEN_OFF
                        getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked -> PlaybackEnvironmentAbort.SCREEN_LOCKED
                        !Settings.canDrawOverlays(host) -> PlaybackEnvironmentAbort.OVERLAY_PERMISSION_LOST
                        focus.packageName != FocusedWindow.GAME_PACKAGE -> PlaybackEnvironmentAbort.GAME_FOCUS_LOST
                        !focus.freshGame(android.os.SystemClock.elapsedRealtime()) -> PlaybackEnvironmentAbort.GAME_FOCUS_STALE
                        input == PlaybackInput.ROOT && focus.window != gameWindow -> PlaybackEnvironmentAbort.GAME_WINDOW_CHANGED
                        else -> null
                    }
                    reason?.let(::recordEnvironmentAbort)
                    return reason == null
                }
                suspend fun prepareResume() {
                    resumingControls = true
                    windows.removeSessionMusic()
                    if (sessionBar?.expanded == true) resizeSessionBar(false) else updateSessionBar()
                    verifySessionWindow()
                }
                fun recordRootReceipt(sourceIndex: Int, receipt: RootTouchOutcome) {
                    measurement?.receipt(sourceIndex, receipt.noteDown, receipt.noteUp, receipt.status)
                    if (receipt.noteDown != null) noteDownReceipts++
                    if (receipt.noteUp != null) noteUpReceipts++
                    if (receipt.status != "OK" && failedRootReceipt == null) {
                        failedRootReceipt = sourceIndex to receipt.status
                    }
                }
                suspend fun playRoot(connection: RootGestureConnection, gesture: CombinedGesture, index: Int?, duration: Long): TapResult {
                    if (gesture.strokes.any { !root.validPoint(it.point) }) return TapResult.InvalidPoint("坐标不在默认屏幕内")
                    return connection.play(gesture, stop = { runner.stopRequested || !environmentValid() },
                        stopImmediately = { runner.stopRequested }) { timing ->
                        val down = timing.noteDown
                        val up = timing.noteUp
                        if (index != null) {
                            recordRootReceipt(index, timing)
                            if (down != null) sessions.recordTiming(index, ActualTiming(
                                down - sessionStartMs, up?.minus(sessionStartMs), 0, duration, "Root ${timing.status}",
                            ))
                            Log.i("DeltaRoot", "session=$sessionId event=$index requestedMs=$duration down=$down up=$up status=${timing.status}")
                        }
                    }
                }
                fun timingResult(result: TapResult): String = when(result) {
                    TapResult.Completed -> "系统报告完成"
                    TapResult.Cancelled -> "系统报告取消"
                    TapResult.Rejected -> "系统拒绝派发"
                    TapResult.TimedOut -> "等待回调超时"
                    TapResult.Busy -> "手势正忙"
                    is TapResult.Unavailable -> result.reason
                    is TapResult.InvalidPoint -> result.reason
                }
                try {
                    ensureActive()
                    fun stopBeforeDispatch(): Boolean {
                        val origin = runner.stopOrigin ?: return false
                        outcome = PlaybackResult(0, fresh.events.size, origin.userRequested,
                            if (origin.userRequested) null else overlayText(R.string.overlay_interrupted), 0, 0)
                        return true
                    }
                    if (stopBeforeDispatch()) return@launch
                    measurement = PerformanceProbe.observer?.game(fresh, prepared.speed, input.name)
                    if (stopBeforeDispatch()) return@launch
                    if (input == PlaybackInput.ROOT) {
                        touch = gameUid()?.let { uid ->
                            val volumeStop: (() -> Unit)? = if (app.preferences.volumeStop.value) ({
                                sessions.stopPlayback(owner, PlaybackStopOrigin.VOLUME_KEY)
                            }) else null
                            root.openTouch(uid, volumeStop)
                        }
                        rootSessionId = root.sessionState.value.id.takeIf { touch != null }
                        rootSessionId?.let { sessionId = it }
                        if (stopBeforeDispatch()) return@launch
                        if (root.releaseUncertain || (touch == null && (fresh.rootTiming != null || !backend.status().available))) {
                            val message = if (root.releaseUncertain) root.status().message
                                else "Root 输入初始化失败。使用无障碍演奏时，请选择无障碍后端并重新预检"
                            outcome = PlaybackResult(0, fresh.events.size, false, message, 0, 0)
                            return@launch
                        }
                        if (touch == null) Log.w("DeltaRoot", "startup fallback to accessibility before touch")
                    }
                    val continuousSequence = if (touch != null && fresh.rootTiming != null) {
                        val points = draft.targets.associate {
                            it.id to Coordinates.toScreen(it.position, before.size)
                        }
                        check(points.values.all(root::validPoint)) { "Root 触控坐标超出默认屏幕" }
                        withContext(Dispatchers.Default) {
                            RootSequencePlanner.build(fresh, points, checkActive = { ensureActive() })
                        }
                    } else null
                    if (stopBeforeDispatch()) return@launch
                    val actualInput = if (touch != null) PlaybackInput.ROOT else PlaybackInput.ACCESSIBILITY
                    sessions.activeInput = actualInput
                    val provenance = prepared.script.provenance
                    val timing = fresh.rootTiming
                    Log.i("DeltaPlayback", "session=$sessionId rootSession=$rootSessionId backend=$actualInput helperReady=${touch != null} " +
                        "songId=${prepared.songId ?: "unsaved"} source=${provenance?.sourceNoteCount} " +
                        "parsed=${provenance?.parsedNoteCount} retained=${provenance?.retainedSourceNoteCount} " +
                        "clipped=${provenance?.overlapClippedNoteCount} unmapped=${provenance?.unmappedCount} " +
                        "converted=${prepared.script.events.size} selected=${prepared.count} planned=${fresh.events.size} " +
                        "skipSemitone=${fresh.skipSemitone} adjustedSemitone=${fresh.adjustedSemitoneNotes} speed=${prepared.speed} " +
                        "preRollMs=${fresh.rootPreRollMs} timing=$timing")
                    outcome = runner.run(fresh,
                        hide = {
                            editorController.removeMarkers()
                            windows.cancelGameMotion()
                            activePanelDrag = null
                            if (panelAttached) { wm.removeViewImmediate(panelView); panelAttached = false }
                            fun controls(withMusic: Boolean) = GameSessionBar(overlayStyle(), app.model.midiWorkspace.name,
                                onTogglePause = {
                                    if (sessions.owns(owner) && !accessibilityGestureActive && !resumingControls &&
                                        sessions.togglePause()) {
                                        updateSessionBar()
                                    }
                                }, onStop = {
                                    if (sessions.stopPlayback(owner)) updateSessionBar()
                                }, onToggleDetails = {
                                    val current = sessionBar
                                    if (current != null && !resumingControls &&
                                        sessions.progress.value.phase == PlaybackStatus.PAUSED) {
                                        resizeSessionBar(!current.expanded)
                                    }
                                }, onToggleMusic = if (withMusic) ::toggleMusic else null)
                            var bar = controls(withMusic = gamePanel != null)
                            var candidate = OverlayGeometry.controlBarOrigin(before.size, bar.compactWidth, bar.compactHeight, screenTargets, sessionInsets)
                            if (candidate == null) {
                                bar = controls(withMusic = false)
                                candidate = OverlayGeometry.controlBarOrigin(before.size, bar.compactWidth, bar.compactHeight, screenTargets, sessionInsets)
                            }
                            val origin = candidate ?: error("演奏控制窗口覆盖目标，请调整校准位置")
                            compactOrigin = origin
                            expandedOrigin = OverlayGeometry.controlBarOrigin(before.size, bar.expandedWidth, bar.expandedHeight, screenTargets, sessionInsets)
                            val lp = windows.gameParams(bar.compactWidth, bar.compactHeight).apply { x = origin.x.toInt(); y = origin.y.toInt() }
                            wm.addView(bar.view, lp)
                            stopView = bar.view
                            sessionBar = bar
                            sessionParams = lp
                            updateSessionBar()
                        },
                        awaitWindows = ::verifySessionWindow,
                        valid = ::environmentValid,
                        dispatch = { targetId, duration ->
                            val target = draft.targets.find { it.id == targetId }
                            if (target == null) TapResult.Unavailable("目标不存在") else {
                                val action = NoteAction(targetId,Coordinates.toScreen(target.position,before.size),NoteActionType.HOLD,duration,android.os.SystemClock.elapsedRealtime(),NoteActionState.DISPATCHING)
                                var dispatched: Long?=null; var callback: Long?=null
                                val index=currentSourceIndex
                                val connection = touch
                                val result = if (connection != null)
                                    playRoot(connection, CombinedGesture.create(action.point, duration, emptyList()), index.takeIf { target.type == TargetType.NOTE }, duration)
                                else backend.perform(action, { dispatched = it }, { callback = it }, FocusedWindow.GAME_PACKAGE)
                                if (target.type == TargetType.NOTE && index != null && connection == null)
                                    measurement?.receipt(index, dispatched, callback, "ACCESS_" + timingResult(result))
                                if(target.type == TargetType.NOTE && index != null && dispatched != null)
                                    sessions.recordTiming(index, ActualTiming(dispatched!!-sessionStartMs,callback?.minus(sessionStartMs),0,duration,timingResult(result)))
                                if (targetId.startsWith("REGION_")) runtimeState = runtimeState.regionResult(Region.valueOf(targetId.removePrefix("REGION_")),result)
                                if (targetId == "SEMITONE_TOGGLE") {
                                    val next = runtimeState.semitoneEnabled?.not()
                                    runtimeState = if (next == null) runtimeState.reset() else runtimeState.semitoneResult(next,result)
                                }
                                result
                            }
                        },
                        restore = {
                            if (!overlayRestored) {
                                windows.removeSessionMusic()
                                var restoreFailure: Exception?=null
                                stopView?.let { view ->
                                    try { wm.removeViewImmediate(view); stopView=null } catch(e: Exception) { restoreFailure=e }
                                }
                                sessionBar = null
                                sessionParams = null
                                if (!destroyed && !closeAfterPlayback) try {
                                    if (!panelAttached) { wm.addView(panelView,panelParams); panelAttached = true }
                                    shown = originalShown
                                    val restoredDisplay = displaySnapshot(host)
                                    val displayChanged = snapshot != restoredDisplay
                                    snapshot = restoredDisplay
                                    gamePanel?.let { windows.updateGameDisplay(restoredDisplay, it, displayChanged) }
                                    windows.resizeGamePanel()
                                    editorController.refreshMarkers()
                                } catch(e: Exception) {
                                    val existing = restoreFailure
                                    if (existing == null) restoreFailure = e else existing.addSuppressed(e)
                                }
                                restoreFailure?.let { throw it }
                                overlayRestored=true
                            }
                        }, onPhase = phaseChanged@{ phase ->
                            if (!sessions.owns(owner)) return@phaseChanged
                            val description=when(phase) {
                                PlaybackPhase.WAITING_FOR_GESTURE -> "当前手势执行中"
                                PlaybackPhase.GESTURE_FINISHED -> "当前手势已结束"
                                PlaybackPhase.RESTORING -> "正在恢复悬浮层"
                                PlaybackPhase.RESTORED -> "悬浮层已恢复"
                                else -> null
                            }
                            if (phase == PlaybackPhase.WAITING_FOR_GESTURE) accessibilityGestureActive = touch == null
                            if (phase == PlaybackPhase.GESTURE_FINISHED) accessibilityGestureActive = false
                            if (phase == PlaybackPhase.RESUMED) resumingControls = false
                            val current = sessions.progress.value
                            if (phase == PlaybackPhase.PAUSED && continuousSequence != null) {
                                pausedState = runtimeState
                                resumeConfirmedUntil = -1L
                                sessions.confirmResume = {
                                    val expected = pausedState
                                    val validEnvironment = environmentValid()
                                    val controlsMatch = expected != null && expected == runtimeState && expected.semitoneEnabled != null
                                    if (!validEnvironment || !controlsMatch) {
                                        if (!controlsMatch) recordEnvironmentAbort(PlaybackEnvironmentAbort.RESUME_STATE_CHANGED)
                                        runtimeState = runtimeState.reset()
                                        sessions.stopPlayback(owner, PlaybackStopOrigin.ENVIRONMENT_CHANGED)
                                        false
                                    } else {
                                        val now = android.os.SystemClock.uptimeMillis()
                                        if (now <= resumeConfirmedUntil) {
                                            resumeConfirmedUntil = -1L
                                            true
                                        } else {
                                            resumeConfirmedUntil = now + 15_000L
                                            val message = withStudioLocale().getString(R.string.session_root_confirm_resume,
                                                expected.pitchRegion?.name ?: "—",
                                                overlayText(if (expected.semitoneEnabled) R.string.session_semitone_on else R.string.session_semitone_off))
                                            Toast.makeText(host, message, Toast.LENGTH_LONG).show()
                                            false
                                        }
                                    }
                                }
                            }
                            if (phase == PlaybackPhase.RESUMED) sessions.confirmResume = null
                            if (current.phase != PlaybackStatus.STOPPING) when (phase) {
                                PlaybackPhase.RUNNING -> if (continuousSequence == null) {
                                    sessions.progress.value = current.copy(phase = PlaybackStatus.PLAYING, state = "正在演奏")
                                }
                                PlaybackPhase.PAUSED -> sessions.progress.value =
                                    current.copy(phase = PlaybackStatus.PAUSED, elapsedMs = runner.elapsedMs())
                                PlaybackPhase.RESUMED -> sessions.progress.value =
                                    current.copy(phase = PlaybackStatus.PLAYING)
                                else -> if (description != null) {
                                    sessions.progress.value = current.copy(state = description)
                                }
                            }
                            updateSessionBar()
                        }, dryRunCompleted=true, warningsConfirmed=prepared.warningsConfirmed,
                        onSessionStarted = {
                            sessionStartMs = it
                            if (continuousSequence == null) playbackStartedAtMs = it
                            clockJob = scope.launch {
                                while (isActive && sessions.owns(owner)) {
                                    val current = sessions.progress.value
                                    if (current.phase in setOf(PlaybackStatus.PLAYING, PlaybackStatus.PAUSING)) {
                                        sessions.progress.value = current.copy(elapsedMs = runner.elapsedMs())
                                    }
                                    updateSessionBar()
                                    delay(200)
                                }
                            }
                        },
                        onEvent = eventChanged@{ completed, key, finished ->
                            if (!sessions.owns(owner)) return@eventChanged
                            if (!finished) currentSourceIndex=fresh.events.getOrNull(completed)?.sourceIndex
                            val current = sessions.progress.value
                            val phase = when (current.phase) {
                                PlaybackStatus.STOPPING, PlaybackStatus.PAUSING, PlaybackStatus.PAUSED -> current.phase
                                else -> PlaybackStatus.PLAYING
                            }
                            sessions.progress.value = current.copy(completed = completed, current = key,
                                elapsedMs = runner.elapsedMs(), phase = phase)
                            if (finished && completed == 1) {
                                sessions.recordConfirmedHistory(owner, completed) { songId ->
                                    app.reportConfirmedPlay(songId)
                                    runCatching { app.preferences.recordSession(songId) }.onFailure { failure ->
                                        Log.w("DeltaPlayback", "session=$sessionId could not record playback history", failure)
                                    }
                                }
                            }
                            updateSessionBar()
                        }, dispatchCombined = { item, duration ->
                            val ids=buildList {
                                if (item.regionSwitch) add("REGION_${item.event.pitchRegion.name}")
                                if (item.semitoneSwitch) add("SEMITONE_TOGGLE")
                            }
                            val controls=ids.mapNotNull { id -> draft.targets.find { it.id == id }?.let { Coordinates.toScreen(it.position,before.size) } }
                            val note=draft.targets.find { it.id == item.event.noteKeyId }
                            var dispatched: Long?=null; var callback: Long?=null
                            val result = if (note == null || controls.size != ids.size || controls.size > 1) TapResult.Unavailable("组合手势目标无效") else try {
                                val gesture = CombinedGesture.create(Coordinates.toScreen(note.position,before.size),duration,controls,leadMs=fresh.combinedLeadMs)
                                val connection = touch
                                if (connection != null) playRoot(connection, gesture, item.sourceIndex, duration)
                                else backend.performCombined(gesture, { dispatched = it }, { callback = it }, FocusedWindow.GAME_PACKAGE)
                            } catch (e: IllegalArgumentException) { TapResult.Unavailable("组合目标重合或时长无效") }
                            if (touch == null) measurement?.receipt(item.sourceIndex, dispatched, callback, "ACCESS_" + timingResult(result))
                            if(dispatched != null)
                                sessions.recordTiming(item.sourceIndex, ActualTiming(dispatched!!-sessionStartMs,callback?.minus(sessionStartMs),if(controls.isEmpty()) 0 else fresh.combinedLeadMs,duration,timingResult(result)))
                            if (item.regionSwitch) runtimeState=runtimeState.regionResult(item.event.pitchRegion,result)
                            if (item.semitoneSwitch) runtimeState=runtimeState.semitoneResult(item.event.semitoneEnabled,result)
                            result
                        }, onResuming = ::prepareResume, dispatchContinuous = continuousSequence?.let { sequence ->
                            var rootSequenceStarted: Long? = null
                            suspend fun runSequence(
                                onNote: (Int, Long?, Long?) -> Unit,
                                isPaused: () -> Boolean,
                                onPaused: () -> Unit,
                                onResumed: () -> Unit,
                            ): ContinuousPlaybackResult = requireNotNull(touch).playSequence(
                                    steps = sequence,
                                    stop = { runner.stopRequested || !environmentValid() },
                                    stopImmediately = { runner.stopRequested },
                                    pause = isPaused,
                                    onReceipt = { index, receipt -> recordRootReceipt(fresh.events[index].sourceIndex, receipt) },
                                    onNote = { index, down, up ->
                                        val item = fresh.events[index]
                                        if (item.regionSwitch)
                                            runtimeState = runtimeState.regionResult(item.event.pitchRegion, TapResult.Completed)
                                        if (item.semitoneSwitch)
                                            runtimeState = runtimeState.semitoneResult(item.event.semitoneEnabled, TapResult.Completed)
                                        onNote(index, down, up)
                                    },
                                    onPaused = onPaused,
                                    onResumed = onResumed,
                                    onStarted = {
                                        runner.continuousStarted(it)
                                        playbackStartedAtMs = it
                                        rootSequenceStarted = it
                                        val progress = sessions.progress.value
                                        if (sessions.owns(owner) && !runner.stopRequested) {
                                            sessions.progress.value = progress.copy(phase = PlaybackStatus.PLAYING, state = "正在演奏")
                                            updateSessionBar()
                                        }
                                    },
                                    beforeResume = {
                                        withTimeoutOrNull(2_000L) {
                                            prepareResume()
                                            val validEnvironment = environmentValid()
                                            val controlsMatch = pausedState == runtimeState && runtimeState.semitoneEnabled != null
                                            if (!controlsMatch) recordEnvironmentAbort(PlaybackEnvironmentAbort.RESUME_STATE_CHANGED)
                                            validEnvironment && controlsMatch
                                        } == true
                                    },
                                    onTiming = { index, planned, down, up ->
                                        val item = fresh.events[index]
                                        val duration = item.predictedEndMs - item.predictedStartMs
                                        measurement?.planned(item.sourceIndex, planned)
                                        val rootOrigin = requireNotNull(rootSequenceStarted)
                                        sessions.recordTiming(item.sourceIndex, ActualTiming(
                                            down - rootOrigin, up - rootOrigin, sequence[index].strokes.last().startMs,
                                            duration, "Root 已派发",
                                        ))
                                        rootMetrics?.record(planned, down, up, duration,
                                            item.predictedStartMs - item.requestedStartMs - fresh.rootPreRollMs)
                                        if (traceTouches) Log.d("DeltaRootTrace", "session=$sessionId index=${item.sourceIndex} " +
                                            "requested=${item.requestedStartMs} planned=$planned down=$down up=$up duration=$duration " +
                                            "pitch=${item.event.midiNote} sourcePitch=${item.sourcePitch(prepared.script)} " +
                                            "key=${item.event.noteKeyId} region=${item.event.pitchRegion} semitone=${item.event.semitoneEnabled} result=OK")
                                    },
                                )
                            val execute: suspend (
                                (Int, Long?, Long?) -> Unit, () -> Boolean, () -> Unit, () -> Unit
                            ) -> ContinuousPlaybackResult = { onNote, isPaused, onPaused, onResumed ->
                                runSequence(onNote, isPaused, onPaused, onResumed)
                            }
                            execute
                        })
                } catch (_: CancellationException) {
                    coroutineCancelled = true
                } catch (e: Exception) {
                    executionFailure = "播放或恢复失败：${e.localizedMessage}"
                    Log.w("DeltaPlayback", "session=$sessionId playback failed", e)
                    if (!destroyed) Toast.makeText(host, executionFailure, Toast.LENGTH_LONG).show()
                }
                finally {
                    clockJob?.cancel()
                    runCatching { windows.removeSessionMusic() }.onFailure {
                        Log.w("DeltaPlayback", "session=$sessionId could not dismiss session music", it)
                    }
                    val cleanup = try {
                        touch?.let { root.closeTouch(it) }
                    } catch (e: Exception) {
                        Log.e("DeltaPlayback", "session=$sessionId rootSession=$rootSessionId cleanup failed", e)
                        RootCleanup.NO_ACK
                    }
                    val origin = runner.stopOrigin
                    val abort = environmentAbort ?:
                        if (origin == PlaybackStopOrigin.OVERLAY_CLOSED) PlaybackEnvironmentAbort.OVERLAY_CLOSED else null
                    measurement?.finish()
                    val finalOutcome = outcome
                    val failure = when {
                        root.releaseUncertain -> root.status().message
                        cleanup?.confirmed == false -> "Root 清理未确认，请在设置中恢复 Root 输入状态"
                        cleanup == RootCleanup.OBSERVED_IDLE -> "游戏触摸中断，Android 输入队列已清理"
                        finalOutcome?.failure != null -> abort?.message ?: finalOutcome.failure
                        else -> executionFailure
                    }
                    if (failure != null || finalOutcome?.stopped != false) {
                        runtimeState = runtimeState.reset()
                    }
                    playbackRunner = null
                    playbackSession = null
                    focus.stop()
                    val current = sessions.progress.value
                    val completed = finalOutcome?.completed ?: current.completed
                    val elapsedMs = finalOutcome?.elapsedMs ?: runner.elapsedMs()
                    val rootTermination = finalOutcome?.rootTermination
                    val diagnosticResult = when {
                        rootTermination == RootSequenceTermination.COMPLETED -> rootTermination.name
                        finalOutcome?.stopped == true -> origin?.name ?: "STOP_CONFIRMED"
                        abort != null -> abort.name
                        rootTermination != null -> rootTermination.name
                        executionFailure != null -> "PLAYBACK_EXCEPTION"
                        coroutineCancelled -> "COROUTINE_CANCELLED"
                        finalOutcome == null -> "INTERRUPTED"
                        finalOutcome.failure != null -> "PLAYBACK_FAILED"
                        else -> "COMPLETED"
                    }
                    val conflictSummary = fresh.rootTimingConflicts.take(4).joinToString(",") {
                        "${it.sourceIndex}/${it.constraint}/${it.availableMs}/${it.requiredMs}/${it.repeatedKey}/${it.controlSetupMs}"
                    }
                    val summary = "planned=${fresh.events.size} completed=$completed remaining=${fresh.events.size - completed} " +
                        "noteDownReceipts=$noteDownReceipts noteUpReceipts=$noteUpReceipts elapsedMs=$elapsedMs " +
                        "failedSourceIndex=${failedRootReceipt?.first} failedReceiptStatus=${failedRootReceipt?.second} " +
                        "startUptimeMs=$playbackStartedAtMs stopRequestUptimeMs=${runner.stopRequestedAtMs} " +
                        "stopOrigin=$origin environmentAbort=$abort environmentAbortUptimeMs=$environmentAbortAtMs " +
                        "switchesRegion=${outcome?.regionSwitches} switchesSemitone=${outcome?.semitoneSwitches} " +
                        "rootTermination=$rootTermination cleanup=$cleanup result=$diagnosticResult " +
                        "timingConflicts=${fresh.rootTimingConflicts.size} " +
                        "firstTimingConflicts(index/constraint/available/required/repeatedKey/controlSetup)=$conflictSummary " +
                        rootMetrics?.summary().orEmpty()
                    Log.i("DeltaPlayback", "session=$sessionId $summary")
                    rootSessionId?.let { id ->
                        runCatching { root.recordDiagnostic(id, summary, diagnosticResult) }.onFailure {
                            Log.w("DeltaPlayback", "session=$id could not record diagnostics", it)
                        }
                    }
                    val terminal = current.copy(phase=if(finalOutcome == null || failure != null) PlaybackStatus.FAILED else PlaybackStatus.COMPLETED,
                        elapsedMs = elapsedMs, stopped = finalOutcome?.stopped == true, state = when {
                        failure != null -> "失败：$failure"
                        finalOutcome == null -> abort?.message ?: overlayText(R.string.overlay_interrupted)
                        finalOutcome.stopped -> overlayText(
                            if (!destroyed && panelAttached) R.string.overlay_stopped_restored else R.string.overlay_stopped_check,
                        )
                        else -> overlayText(
                            if (!destroyed && panelAttached) R.string.overlay_completed_restored else R.string.overlay_completed_check,
                        )
                    })
                    if (sessions.finishSession(owner, terminal)) {
                        if (closeAfterPlayback) stopSelf()
                        else if (!destroyed && outcome != null && failure == null) {
                            queuedTrack?.let { gamePanel?.selectTrack(it, play = true) }
                        }
                    }
                }
            }
            return null
        }
    }
}
