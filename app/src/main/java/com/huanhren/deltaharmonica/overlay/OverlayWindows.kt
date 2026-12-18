package com.huanhren.deltaharmonica.overlay

import android.app.Service
import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import android.content.res.Configuration
import android.view.ViewConfiguration
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.combine
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowInsets
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.DisplaySnapshot
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.CalibrationPanelFrame
import com.huanhren.deltaharmonica.ui.placeCalibrationPanel
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal class OverlayWindows(private val host: CalibrationOverlayService) {
    private var gameMotion: ValueAnimator? = null
    private var gameInsets = OverlayInsets()
    private var gameAnchor = NormalizedPoint(1f, .24f)
    private var settlingGameDrag = false
    private var settlingGamePosition: ScreenPoint? = null
    private var calibrationSpringCallback: Choreographer.FrameCallback? = null
    private var calibrationTargetFrame: CalibrationPanelFrame? = null
    private val calibrationSpringState = FloatArray(8)
    private var calibrationLastFrameNanos = 0L
    private var gameSizingMode = -1
    private val musicPrefs get() = host.app.musicCenterPreferences
    private var gameTargetWidth = 0
    private var gameTargetHeight = 0

    fun showGamePanel() {
        with(host) {
            val model = app.model
            var appearance = app.preferences.appearance.value
            val style = overlayStyle(appearance)
            val display = displaySnapshot(this)
            val size = display.size
            snapshot = display
            gameInsets = readGameInsets()
            val player = GamePlayerPanel(style, model, { attachedLayout }, { resizeGamePanel(animateReposition = settlingGameDrag) },
                ::attachPlayerDrag, onClose = {
                    closeAfterPlayback = true
                    if (!sessions.stopPlayback()) stopSelf()
                }, onArm = coordinator::armPlayback, scope = scope, musicPrefs = musicPrefs,
                onKeyboard = ::setMusicKeyboard, displayHeight = gameInsets.availableHeight(size),
                displayWidth = gameInsets.availableWidth(size), renderBlocked = { activePanelDrag != null })
            gamePanel = player
            panel = player.view
            gameDisplay = size
            gameAnchor = readPlayerAnchor(size, player)
            gameSizingMode = player.sizingMode
            val capsule = playerCapsule(size, player)
            gameTargetWidth = capsule.width
            gameTargetHeight = capsule.height
            val origin = capsule.originOf(gameAnchor)
            panelParams = gameParams(capsule.width, capsule.height).apply {
                x = origin.x.roundToInt()
                y = origin.y.roundToInt()
            }
            player.view.setOnApplyWindowInsetsListener { view, insets ->
                view.post { if (gamePanel === player && panelAttached) checkDisplay() }
                insets
            }
            wm.addView(player.view, panelParams)
            panelAttached = true
            gamePanelJob = scope.launch {
                launch { sessions.progress.collect(player::applyProgress) }
                launch {
                    app.preferences.appearance.collect { next ->
                        if (next != appearance) {
                            appearance = next
                            player.updateStyle(overlayStyle(next))
                        }
                    }
                }
                launch {
                    combine(model.songs.items, model.songs.problems, model.libraryLoading, model.libraryBusy, model.libraryError) {
                            _, _, _, _, _ -> Unit
                    }.collect { player.refresh() }
                }
                launch {
                    combine(model.imports.state, snapshotFlow {
                        val workspace = model.midiWorkspace
                        Triple(workspace.name, workspace.range, workspace.speed)
                    }) { _, _ -> Unit }.collect { player.refresh() }
                }
                launch { snapshotFlow { model.midiWorkspace.skipSemitone }.collect(player::applySemitonePreference) }
            }
        }
    }

    fun readPlayerAnchor(size: ScreenSize, game: GamePlayerPanel): NormalizedPoint = with(host) {
        anchorStore.readPlayerAnchor(size) { playerCapsule(it, game) }
    }

    fun playerCapsule(size: ScreenSize, game: GamePlayerPanel) = with(host) {
        OverlayFootprint(
        size,
        minOf(game.collapsedWidth, gameInsets.availableWidth(size)),
        minOf(game.collapsedHeight, gameInsets.availableHeight(size)),
        game.screenMargin,
        gameInsets,
    )
    }

    fun playerOrigin(size: ScreenSize, game: GamePlayerPanel, width: Int, height: Int): ScreenPoint = with(host) {
        OverlayFootprint(size, width, height, game.screenMargin, gameInsets).originOf(gameAnchor, playerCapsule(size, game))
    }

    fun cancelGameMotion() {
        with(host) {
            gameMotion?.cancel()
            gameMotion = null
        }
    }

    fun updatePanelWindow(lp: WindowManager.LayoutParams, view: View, width: Int, height: Int, origin: ScreenPoint) {
        with(host) {
            val x = origin.x.roundToInt()
            val y = origin.y.roundToInt()
            if (!panelAttached || (lp.width == width && lp.height == height && lp.x == x && lp.y == y)) return
            lp.width = width
            lp.height = height
            lp.x = x
            lp.y = y
            wm.updateViewLayout(view, lp)
        }
    }

    fun animateGameWindow(width: Int, height: Int, target: ScreenPoint, animate: Boolean) {
        with(host) {
            val game = gamePanel ?: return
            val view = game.view
            val margin = game.screenMargin
            val lp = panelParams ?: return
            val size = gameDisplay ?: return
            cancelGameMotion()
            if (!animate || app.preferences.appearance.value.reducedEffects || !ValueAnimator.areAnimatorsEnabled() ||
                (lp.width == width && lp.height == height && lp.x == target.x.roundToInt() && lp.y == target.y.roundToInt())) {
                updatePanelWindow(lp, view, width, height, target)
                return
            }
            val startX = lp.x
            val startY = lp.y
            val startWidth = lp.width
            val startHeight = lp.height
            gameMotion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (startWidth == width && startHeight == height) 220L else 260L
                interpolator = PathInterpolator(.20f, 0f, 0f, 1f)
                addUpdateListener { animation ->
                    val f = animation.animatedValue as Float
                    val w = (startWidth + (width - startWidth) * f).roundToInt()
                    val h = (startHeight + (height - startHeight) * f).roundToInt()
                    val position = ScreenPoint(startX + (target.x - startX) * f, startY + (target.y - startY) * f)
                    updatePanelWindow(lp, view, w, h, OverlayFootprint(size, w, h, margin, gameInsets).clamp(position))
                }
                start()
            }
        }
    }

    fun resizeGamePanel(animateReposition: Boolean = false) {
        with(host) {
            val game = gamePanel ?: return
            val lp = panelParams ?: return
            if (!panelAttached || activePanelDrag != null) return
            val size = gameDisplay ?: return
            val capsule = playerCapsule(size, game)
            val maxHeight = (gameInsets.availableHeight(size) - 2 * game.screenMargin).coerceAtLeast(1)
            val width = if (game.minimized) capsule.width else
                minOf(game.preferredWidth, (gameInsets.availableWidth(size) - 2 * game.screenMargin).coerceAtLeast(1))
            val height = if (game.minimized) capsule.height else {
                game.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
                game.view.measuredHeight.coerceIn(1, maxHeight)
            }
            val retained = settlingGamePosition
            if (retained != null) savePlayerDrag(game, size, width, height, retained, cancelled = true)
            val changeMode = gameSizingMode != game.sizingMode
            gameSizingMode = game.sizingMode
            if (!changeMode && gameMotion?.isRunning == true && gameTargetWidth == width && gameTargetHeight == height &&
                !app.preferences.appearance.value.reducedEffects && ValueAnimator.areAnimatorsEnabled()) return
            gameTargetWidth = width
            gameTargetHeight = height
            val target = playerOrigin(size, game, width, height)
            val atTarget = lp.width == width && lp.height == height && lp.x == target.x.roundToInt() && lp.y == target.y.roundToInt()
            if (!changeMode && atTarget) return
            animateGameWindow(width, height, target, retained == null && (changeMode || animateReposition))
        }
    }

    fun attachPlayerDrag(view: View, onClick: (() -> Unit)?) {
        with(host) {
            var interruptedMotion = false
            attachPanelDrag(view, onClick, beforeDrag = {
                interruptedMotion = gameMotion?.isRunning == true
                cancelGameMotion()
                true
            }, keepPositionOnCancel = true, margin = { gamePanel?.screenMargin ?: 0 }, windowInsets = { gameInsets }) { release, cancelled ->
                val game = gamePanel ?: return@attachPanelDrag
                val size = gameDisplay ?: return@attachPanelDrag
                val lp = panelParams ?: return@attachPanelDrag
                val retained = release ?: if (cancelled && interruptedMotion) {
                    ScreenPoint(lp.x.toFloat(), lp.y.toFloat())
                } else null
                if (!cancelled && release != null) savePlayerDrag(game, size, lp.width, lp.height, release, cancelled = false)
                settlingGameDrag = !cancelled && (release != null || interruptedMotion)
                settlingGamePosition = retained.takeIf { cancelled }
                try {
                    game.flushPendingRender()
                    resizeGamePanel(animateReposition = settlingGameDrag)
                } finally {
                    settlingGameDrag = false
                    settlingGamePosition = null
                }
            }
        }
    }

    fun savePlayerDrag(
        game: GamePlayerPanel, size: ScreenSize, width: Int, height: Int, point: ScreenPoint, cancelled: Boolean,
    ) {
        with(host) {
            val footprint = OverlayFootprint(size, width, height, game.screenMargin, gameInsets)
            val next = playerCapsule(size, game).anchorAfterPlayerDrag(footprint.clamp(point), footprint, gameAnchor, cancelled)
            if (next == gameAnchor) return
            gameAnchor = next
            anchorStore.writePlayerAnchor(size, gameAnchor)
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun attachPanelDrag(
        handle: View,
        onClick: (() -> Unit)?,
        beforeDrag: () -> Boolean = { false },
        keepPositionOnCancel: Boolean = false,
        margin: () -> Int,
        windowInsets: () -> OverlayInsets = { OverlayInsets() },
        finish: (ScreenPoint?, Boolean) -> Unit,
    ) {
        with(host) {
            val threshold = ViewConfiguration.get(this).scaledTouchSlop
            if (onClick != null) handle.setOnClickListener { onClick() }
            handle.setOnTouchListener(object : View.OnTouchListener {
                private var gesture: OverlayDrag? = null
                private var footprint: OverlayFootprint? = null
                private var gestureDisplay: DisplaySnapshot? = null
                private var pointerId = MotionEvent.INVALID_POINTER_ID
                private var movePosted = false

                private val applyMove = Runnable {
                    movePosted = false
                    val active = gesture ?: return@Runnable
                    val bounds = footprint ?: return@Runnable
                    val origin = active.lastPosition ?: return@Runnable
                    val lp = panelParams ?: return@Runnable
                    val panelView = panel ?: return@Runnable
                    if (activePanelDrag === active && snapshot == gestureDisplay) {
                        updatePanelWindow(lp, panelView, bounds.width, bounds.height, origin)
                    }
                }

                private fun clearPostedMove() {
                    if (!movePosted) return
                    handle.removeCallbacks(applyMove)
                    movePosted = false
                }

                override fun onTouch(view: View, event: MotionEvent): Boolean {
                    val lp = panelParams ?: return false
                    val panelView = panel ?: return false
                    val display = snapshot ?: return false
                    if (!panelAttached) return false
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        clearPostedMove()
                        val useVisibleFrame = beforeDrag() && panelView.width > 0 && panelView.height > 0
                        val origin = if (useVisibleFrame) {
                            val location = IntArray(2)
                            panelView.getLocationOnScreen(location)
                            ScreenPoint(location[0].toFloat(), location[1].toFloat())
                        } else ScreenPoint(lp.x.toFloat(), lp.y.toFloat())
                        val width = if (useVisibleFrame) panelView.width else lp.width
                        val height = if (useVisibleFrame) panelView.height else lp.height
                        val bounds = OverlayFootprint(display.size, width, height, margin(), windowInsets())
                        val clamped = bounds.clamp(origin)
                        if (useVisibleFrame) updatePanelWindow(lp, panelView, width, height, clamped)
                        val start = OverlayDrag(ScreenPoint(event.rawX, event.rawY), clamped, threshold)
                        gesture = start
                        activePanelDrag = start
                        footprint = bounds
                        gestureDisplay = display
                        pointerId = event.getPointerId(0)
                        if (onClick != null) view.isPressed = true
                        return true
                    }
                    val active = gesture ?: return true
                    if (activePanelDrag !== active) {
                        clearPostedMove()
                        gesture = null
                        view.isPressed = false
                        return true
                    }
                    val bounds = footprint ?: return true
                    val sameDisplay = display == gestureDisplay
                    val release = event.actionMasked == MotionEvent.ACTION_UP
                    val cancelled = !sameDisplay || event.pointerCount != 1 || event.getPointerId(0) != pointerId ||
                        event.actionMasked == MotionEvent.ACTION_CANCEL
                    if (event.actionMasked == MotionEvent.ACTION_MOVE && !cancelled) {
                        if (active.position(ScreenPoint(event.rawX, event.rawY), bounds) != null && !movePosted) {
                            view.isPressed = false
                            movePosted = true
                            handle.postOnAnimation(applyMove)
                        }
                        return true
                    }
                    if (!release && !cancelled) return true

                    clearPostedMove()
                    val origin = when {
                        !cancelled -> active.position(ScreenPoint(event.rawX, event.rawY), bounds)
                        sameDisplay && keepPositionOnCancel -> active.lastPosition
                        else -> null
                    }
                    if (origin != null) updatePanelWindow(lp, panelView, bounds.width, bounds.height, origin)
                    activePanelDrag = null
                    gesture = null
                    view.isPressed = false
                    if (release && !cancelled && origin == null && onClick != null) view.performClick()
                    finish(origin, cancelled)
                    return true
                }
            })
        }
    }

    fun setMusicKeyboard(focusable: Boolean) {
        with(host) {
            val view = panel ?: return
            val params = panelParams ?: return
            if (!panelAttached || gamePanel == null || (focusable && playbackRunner != null)) return
            val mask = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            params.flags = if (focusable) (params.flags and mask.inv()) or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                else params.flags or mask
            params.softInputMode = if (focusable) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
            wm.updateViewLayout(view, params)
        }
    }

    fun removeSessionMusic() {
        with(host) {
            val window = sessionMusicView ?: return
            sessionMusicView = null
            try {
                gamePanel?.music()?.hide()
            } finally {
                val _ = runCatching { wm.removeViewImmediate(window) }
            }
        }
    }

    fun params(width: Int, height: Int) = with(host) {
        WindowManager.LayoutParams(width, height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT }
    }

    fun gameParams(width: Int, height: Int) = with(host) {
        params(width, height).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH
        if (Build.VERSION.SDK_INT >= 30) {
            // Apply insets once in display coordinates. WindowManager must use the same full display origin.
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // The system also checks obscuring opacity when a touch passes through an in-frame corner.
            getSystemService(InputManager::class.java)?.let { alpha = it.maximumObscuringOpacityForTouch }
        }
    }
    }

    @Suppress("DEPRECATION")
    fun readGameInsets(): OverlayInsets {
        with(host) {
            if (Build.VERSION.SDK_INT >= 30) {
                val insets = wm.currentWindowMetrics.windowInsets
                val visible = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.mandatorySystemGestures())
                val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                return OverlayInsets(
                    maxOf(visible.left, cutout.left), maxOf(visible.top, cutout.top),
                    maxOf(visible.right, cutout.right), maxOf(visible.bottom, cutout.bottom),
                )
            }
            val insets = gamePanel?.view?.rootWindowInsets ?: return OverlayInsets()
            val bars = OverlayInsets(
                insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
            )
            if (Build.VERSION.SDK_INT < 28) return bars
            val cutout = insets.displayCutout ?: return bars
            return OverlayInsets(
                maxOf(bars.left, cutout.safeInsetLeft), maxOf(bars.top, cutout.safeInsetTop),
                maxOf(bars.right, cutout.safeInsetRight), maxOf(bars.bottom, cutout.safeInsetBottom),
            )
        }
    }

    fun dp(value: Int) = with(host) {
        (value * resources.displayMetrics.density).roundToInt()
    }

    fun calibrationCapsule(display: ScreenSize, editor: GameCalibrationPanel) = with(host) {
        OverlayFootprint(display, editor.collapsedWidth, editor.collapsedHeight, editor.screenMargin)
    }

    fun calibrationOrigin(display: ScreenSize, editor: GameCalibrationPanel, width: Int, height: Int): ScreenPoint = with(host) {
        OverlayFootprint(display, width, height, editor.screenMargin)
            .originOf(calibrationAnchor ?: NormalizedPoint(1f, .16f), calibrationCapsule(display, editor))
    }

    fun cancelCalibrationMotion() {
        with(host) {
            calibrationSpringCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
            calibrationSpringCallback = null
            calibrationTargetFrame = null
            calibrationLastFrameNanos = 0L
            calibrationSpringState.fill(0f)
        }
    }

    fun animateCalibrationWindow(frame: CalibrationPanelFrame, animate: Boolean) {
        with(host) {
            val editor = calibrationPanel ?: return
            val lp = panelParams ?: return
            val view = editor.view
            val target = ScreenPoint(frame.left.toFloat(), frame.top.toFloat())
            if (!animate || app.preferences.appearance.value.reducedEffects || !ValueAnimator.areAnimatorsEnabled()) {
                cancelCalibrationMotion()
                updatePanelWindow(lp, view, frame.width, frame.height, target)
                return
            }
            if (calibrationSpringCallback != null && calibrationTargetFrame == frame) return
            if (calibrationSpringCallback == null &&
                lp.width == frame.width && lp.height == frame.height && lp.x == frame.left && lp.y == frame.top
            ) {
                return
            }
            if (calibrationSpringCallback == null) {
                calibrationSpringState[0] = lp.x.toFloat()
                calibrationSpringState[1] = lp.y.toFloat()
                calibrationSpringState[2] = lp.width.toFloat()
                calibrationSpringState[3] = lp.height.toFloat()
                calibrationSpringState[4] = 0f
                calibrationSpringState[5] = 0f
                calibrationSpringState[6] = 0f
                calibrationSpringState[7] = 0f
                calibrationLastFrameNanos = 0L
            }
            calibrationTargetFrame = frame
            if (calibrationSpringCallback != null) return
            val omega = (2.0 * Math.PI / 0.22).toFloat()
            val damping = 0.90f
            val callback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    val activeEditor = calibrationPanel
                    val activeLp = panelParams
                    val goal = calibrationTargetFrame
                    if (!panelAttached || activeEditor == null || activeLp == null || goal == null) {
                        cancelCalibrationMotion()
                        return
                    }
                    if (app.preferences.appearance.value.reducedEffects || !ValueAnimator.areAnimatorsEnabled()) {
                        cancelCalibrationMotion()
                        updatePanelWindow(
                            activeLp,
                            activeEditor.view,
                            goal.width,
                            goal.height,
                            ScreenPoint(goal.left.toFloat(), goal.top.toFloat()),
                        )
                        return
                    }
                    val dt = if (calibrationLastFrameNanos == 0L) 0.016f
                    else ((frameTimeNanos - calibrationLastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
                    calibrationLastFrameNanos = frameTimeNanos
                    val goals = floatArrayOf(goal.left.toFloat(), goal.top.toFloat(), goal.width.toFloat(), goal.height.toFloat())
                    var settled = true
                    for (i in 0..3) {
                        var pos = calibrationSpringState[i]
                        var vel = calibrationSpringState[i + 4]
                        val subSteps = 2
                        val h = dt / subSteps
                        repeat(subSteps) {
                            val accel = -omega * omega * (pos - goals[i]) - 2f * damping * omega * vel
                            vel += accel * h
                            pos += vel * h
                        }
                        calibrationSpringState[i] = pos
                        calibrationSpringState[i + 4] = vel
                        if (kotlin.math.abs(pos - goals[i]) > 0.5f || kotlin.math.abs(vel) > 4f) {
                            settled = false
                        }
                    }
                    if (settled) {
                        cancelCalibrationMotion()
                        updatePanelWindow(activeLp, activeEditor.view, goal.width, goal.height,
                            ScreenPoint(goal.left.toFloat(), goal.top.toFloat()))
                    } else {
                        updatePanelWindow(
                            activeLp,
                            activeEditor.view,
                            calibrationSpringState[2].roundToInt().coerceAtLeast(1),
                            calibrationSpringState[3].roundToInt().coerceAtLeast(1),
                            ScreenPoint(calibrationSpringState[0], calibrationSpringState[1]),
                        )
                        Choreographer.getInstance().postFrameCallback(this)
                    }
                }
            }
            calibrationSpringCallback = callback
            Choreographer.getInstance().postFrameCallback(callback)
        }
    }

    fun resizeCalibrationPanel() {
        with(host) {
            val editor = calibrationPanel ?: return
            val display = snapshot ?: return
            if (!panelAttached || activePanelDrag != null) return
            val safeFrame = calibrationFrame(display, editor)
            if (safeFrame == null && !editor.minimized) {
                editor.minimize()
                return
            }
            val frame = safeFrame ?: fallbackCalibrationCapsule(display.size, editor)
            animateCalibrationWindow(frame, animate = true)
        }
    }

    fun calibrationFrame(display: DisplaySnapshot, editor: GameCalibrationPanel): CalibrationPanelFrame? {
        with(host) {
            val size = display.size
            val margin = editor.screenMargin
            val bounds = CalibrationPanelFrame(margin, margin, size.width - 2 * margin, size.height - 2 * margin)
            val points = layout?.takeIf { display.supported && OverlayGeometry.compatible(it, size) }
                ?.targets.orEmpty().map { Coordinates.toScreen(it.position, size) }
            val width = if (editor.minimized) editor.collapsedWidth else editor.preferredWidth
            val height = when {
                editor.minimized -> editor.collapsedHeight
                points.isEmpty() -> minOf(editor.maxHeight, (bounds.height / 2).coerceAtLeast(editor.minimumHeight))
                else -> editor.maxHeight
            }
            return placeCalibrationPanel(
                bounds, width, if (editor.minimized) editor.collapsedHeight * 2 else editor.minimumWidth,
                if (editor.minimized) editor.collapsedHeight else editor.minimumHeight,
                height, points, dp(28),
                calibrationOrigin(size, editor, width.coerceAtMost(bounds.width).coerceAtLeast(1),
                    height.coerceAtMost(bounds.height).coerceAtLeast(1)),
            )
        }
    }

    fun fallbackCalibrationCapsule(size: ScreenSize, editor: GameCalibrationPanel): CalibrationPanelFrame {
        with(host) {
            val width = minOf(editor.collapsedWidth, size.width)
            val height = minOf(editor.collapsedHeight, size.height)
            val origin = calibrationOrigin(size, editor, width, height)
            return CalibrationPanelFrame(origin.x.roundToInt(), origin.y.roundToInt(), width, height)
        }
    }

    fun attachCalibrationDrag(view: View, onClick: (() -> Unit)?) {
        with(host) {
            attachPanelDrag(view, onClick, beforeDrag = {
                val running = calibrationSpringCallback != null
                cancelCalibrationMotion()
                running
            }, keepPositionOnCancel = true, margin = { calibrationPanel?.screenMargin ?: 0 }) { release, _ ->
                val editor = calibrationPanel ?: return@attachPanelDrag
                val size = snapshot?.size ?: return@attachPanelDrag
                val lp = panelParams ?: return@attachPanelDrag
                if (release != null) {
                    val footprint = OverlayFootprint(size, lp.width, lp.height, editor.screenMargin)
                    val anchor = calibrationCapsule(size, editor)
                        .freeAnchorAt(release, footprint, calibrationAnchor ?: NormalizedPoint(1f, .16f))
                    calibrationAnchor = anchor
                    anchorStore.writeCalibrationAnchor(size, anchor)
                }
                if (calibrationStylePending) {
                    calibrationStylePending = false
                    editor.updateStyle(overlayStyle())
                }
                resizeCalibrationPanel()
                editorController.orderMarkersBelowPanel()
            }
        }
    }

    fun updateGameDisplay(next: DisplaySnapshot, game: GamePlayerPanel, displayChanged: Boolean) {
        with(host) {
            val insets = readGameInsets()
            if (!displayChanged && next.size == gameDisplay && insets == gameInsets) return
            val lastDragPoint = activePanelDrag?.lastPosition
            val previousSize = gameDisplay
            val params = panelParams
            val orientationChanged = previousSize?.orientation != next.size.orientation
            if (orientationChanged && lastDragPoint != null && previousSize != null && params != null) {
                savePlayerDrag(game, previousSize, params.width, params.height, lastDragPoint, cancelled = true)
            }
            activePanelDrag = null
            cancelGameMotion()
            gameDisplay = next.size
            gameInsets = insets
            if (orientationChanged) gameAnchor = readPlayerAnchor(next.size, game)
            settlingGamePosition = lastDragPoint.takeUnless { orientationChanged }
            try {
                game.markBounds(insets.availableWidth(next.size), insets.availableHeight(next.size))
                game.flushPendingRender()
            } finally {
                settlingGamePosition = null
            }
        }
    }
}
