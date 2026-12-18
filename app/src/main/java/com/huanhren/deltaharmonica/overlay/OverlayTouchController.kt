package com.huanhren.deltaharmonica.overlay

import android.app.Service
import android.util.Log
import android.view.Choreographer
import android.view.View
import com.huanhren.deltaharmonica.DeltaHarmonicaApp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.TapResult
import com.huanhren.deltaharmonica.input.NoteAction
import com.huanhren.deltaharmonica.input.NoteActionType
import com.huanhren.deltaharmonica.input.NoteActionState
import com.huanhren.deltaharmonica.input.FocusedWindow
import com.huanhren.deltaharmonica.input.RootGestureConnection
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.currentPlaybackControls
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal class OverlayTouchController(private val host: CalibrationOverlayService) {
    private var testState = OverlayTestState.READY
    private var currentAction: NoteAction? = null

    suspend fun nextFrame() = with(host) {
        suspendCancellableCoroutine<Unit> { continuation ->
        val choreographer = Choreographer.getInstance()
        val callback = Choreographer.FrameCallback { if (continuation.isActive) continuation.resume(Unit) }
        choreographer.postFrameCallback(callback)
        continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
    }
    }

    fun confirmRegion(region: Region) {
        with(host) {
            if (calibrationTesting) {
                editorController.setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            runtimeState = runtimeState.confirmRegion(region)
            editorController.setCalibrationNotice(R.string.game_cal_region_synced)
        }
    }

    fun confirmSemitone(enabled: Boolean) {
        with(host) {
            if (calibrationTesting) {
                editorController.setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            runtimeState = runtimeState.confirmSemitone(enabled)
            editorController.setCalibrationNotice(R.string.game_cal_semitone_synced)
        }
    }

    fun requestRegion(region: Region) {
        with(host) {
            if (calibrationTesting) {
                editorController.setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            if (!controlsCalibrated) {
                editorController.setCalibrationNotice(R.string.game_cal_coordinates_needed)
                return
            }
            if (runtimeState.planRegion(region) == ControlDecision.SKIP) {
                editorController.setCalibrationNotice(R.string.game_cal_region_skip)
                return
            }
            testClick(targetOverride = "REGION_${region.name}") { result ->
                runtimeState = runtimeState.regionResult(region, result)
                editorController.setCalibrationNotice(if (result == TapResult.Completed) R.string.game_cal_region_sent else R.string.game_cal_control_failed)
            }
        }
    }

    fun requestSemitone(next: Boolean) {
        with(host) {
            if (calibrationTesting) {
                editorController.setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            when (runtimeState.planSemitone(next)) {
                ControlDecision.NEEDS_SYNC -> {
                    editorController.setCalibrationNotice(R.string.game_cal_semitone_need_sync)
                    return
                }
                ControlDecision.SKIP -> {
                    editorController.setCalibrationNotice(R.string.game_cal_semitone_skip)
                    return
                }
                ControlDecision.SEND -> Unit
            }
            if (!controlsCalibrated) {
                editorController.setCalibrationNotice(R.string.game_cal_coordinates_needed)
                return
            }
            testClick(targetOverride = "SEMITONE_TOGGLE") { result ->
                runtimeState = runtimeState.semitoneResult(next, result)
                editorController.setCalibrationNotice(if (result == TapResult.Completed) R.string.game_cal_semitone_sent else R.string.game_cal_control_failed)
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun testClick(durationMs: Long? = null, actionType: NoteActionType = NoteActionType.TAP,
        targetOverride: String? = null, onControlResult: ((TapResult) -> Unit)? = null) {
        with(host) {
            if (saving || playbackSession != null || testJob?.isActive == true || !currentPlaybackControls().canStart ||
                app.model.overlayTesting || app.model.state.value.let { it.testing || it.saving || it.enablingAccessibility || it.checkingRoot }) {
                editorController.setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            val draft = layout ?: return
            val before = snapshot ?: return
            val targetId = targetOverride ?: selected ?: run {
                editorController.setCalibrationNotice(R.string.game_cal_choose_target)
                return
            }
            if (dirty) {
                editorController.setCalibrationNotice(R.string.game_cal_save_before_test)
                return
            }
            val chosen = draft.targets.find { it.id == targetId }
            if (chosen == null) {
                editorController.setCalibrationNotice(R.string.game_cal_target_missing)
                return
            }
            if (durationMs != null && chosen.type != TargetType.NOTE) {
                editorController.setCalibrationNotice(R.string.game_cal_note_required)
                return
            }
            val app = application as DeltaHarmonicaApp
            val backend = app.accessibilityBackend
            val root = app.rootBackend
            editorController.updateServiceStatus()
            if (root.releaseUncertain && !root.preferred) {
                editorController.setCalibrationNotice(R.string.game_cal_root_release)
                return
            }
            if (!root.preferred && !backend.status().available) {
                editorController.setCalibrationNotice(R.string.game_cal_input_needed)
                return
            }
            if (!before.supported || displaySnapshot(this) != before || draft.referenceDisplay == null || !OverlayGeometry.compatible(draft, before.size)) {
                editorController.setCalibrationNotice(R.string.game_cal_layout_required)
                return
            }
            val manualControl = onControlResult == null && durationMs == null && chosen.type != TargetType.NOTE
            if (manualControl) runtimeState = runtimeState.reset()
            val panelView = panel ?: return
            val originalShown = shown
            calibrationTesting = true
            app.model.overlayTesting = true
            calibrationResult = ""
            editorController.setCalibrationNotice(R.string.game_cal_busy)
            testJob = scope.launch(Dispatchers.Main, start = CoroutineStart.ATOMIC) {
                var result: TapResult? = null
                var staleCalibration = false
                var touch: RootGestureConnection? = null
                try {
                    ensureActive()
                    if (root.preferred && root.checkAccessForUse().available) touch = coordinator.gameUid()?.let { root.openTouch(it) }
                    if (root.releaseUncertain) {
                        result = TapResult.Unavailable(root.status().message)
                        return@launch
                    }
                    if (touch == null && !backend.status().available) {
                        result = TapResult.Unavailable("Root 输入不可用，无障碍回退未连接")
                        return@launch
                    }
                    result = OverlayTapCoordinator.execute(draft, targetId, before.size, true,
                        hide = {
                            testState = OverlayTestState.HIDING_OVERLAYS
                            editorController.removeMarkers()
                            windows.cancelGameMotion()
                            activePanelDrag = null
                            if (panelAttached) { wm.removeViewImmediate(panelView); panelAttached = false }
                        },
                        awaitWindows = {
                            nextFrame()
                            nextFrame()
                            staleCalibration = app.layouts.load() != draft
                            check(!staleCalibration) { overlayText(R.string.calibration_conflict) }
                        },
                        environmentValid = { !destroyed && !root.releaseUncertain && !app.model.state.value.testing &&
                            currentPlaybackControls().canStart && displaySnapshot(host) == before &&
                            (touch != null || backend.status().available) },
                        dispatch = { point ->
                            testState = OverlayTestState.DISPATCHING
                            val rootTouch = touch
                            if (rootTouch != null) rootTouch.play(
                                CombinedGesture.create(point, durationMs ?: 60L, emptyList()),
                                stop = { destroyed || displaySnapshot(host) != before },
                            ) else {
                                val action = NoteAction(targetId, point, actionType, durationMs ?: 60L,
                                    android.os.SystemClock.elapsedRealtime(), NoteActionState.DISPATCHING)
                                currentAction = action
                                val outcome = backend.perform(action, expectedPackage = FocusedWindow.GAME_PACKAGE)
                                currentAction = action.copy(state = when (outcome) {
                                    TapResult.Completed -> NoteActionState.COMPLETED
                                    TapResult.Cancelled -> NoteActionState.CANCELLED
                                    else -> NoteActionState.FAILED
                                }, failureReason = when (outcome) {
                                    is TapResult.Unavailable -> outcome.reason
                                    is TapResult.InvalidPoint -> outcome.reason
                                    TapResult.TimedOut -> "超时，释放状态未确认"
                                    TapResult.Rejected -> "系统拒绝手势"
                                    TapResult.Busy -> "已有手势执行中"
                                    else -> null
                                })
                                outcome
                            }
                        },
                        restore = {
                            testState = OverlayTestState.RESTORING_OVERLAYS
                            if (!destroyed) {
                                shown = originalShown
                                editorController.acceptCalibrationDisplay(displaySnapshot(host))
                                if (!panelAttached) {
                                    wm.addView(panelView, panelParams)
                                    panelAttached = true
                                    markersNeedOrdering = false
                                }
                                windows.resizeCalibrationPanel()
                            }
                        })
                } catch (_: CancellationException) {
                    result = TapResult.Cancelled
                } catch (e: Exception) {
                    result = TapResult.Unavailable("恢复悬浮层失败：${e.localizedMessage}")
                    Log.w("DeltaCalibration", "Test gesture or overlay restoration failed", e)
                } finally {
                    try {
                        touch?.let {
                            result = root.resultAfterRelease(root.closeTouch(it), result ?: TapResult.Cancelled)
                        }
                    } finally {
                        calibrationTesting = false
                        app.model.overlayTesting = false
                    }
                    if (!destroyed && panelAttached) {
                        val live = displaySnapshot(host)
                        if (live != snapshot) editorController.acceptCalibrationDisplay(live)
                        testState = when (result) {
                            TapResult.Completed -> OverlayTestState.GESTURE_COMPLETED
                            TapResult.Cancelled -> OverlayTestState.GESTURE_CANCELLED
                            else -> OverlayTestState.FAILED
                        }
                        calibrationResult = overlayText(when (result) {
                            TapResult.Completed -> R.string.game_cal_test_completed
                            TapResult.Cancelled -> R.string.game_cal_test_cancelled
                            TapResult.TimedOut -> R.string.game_cal_test_timeout
                            TapResult.Rejected -> R.string.game_cal_test_rejected
                            TapResult.Busy -> R.string.game_cal_test_busy
                            else -> R.string.game_cal_test_incomplete
                        })
                        calibrationNotice = when {
                            root.releaseUncertain -> overlayText(R.string.game_cal_root_release)
                            staleCalibration -> overlayText(R.string.calibration_conflict)
                            manualControl -> overlayText(R.string.game_cal_manual_control)
                            else -> ""
                        }
                        editorController.updateServiceStatus()
                        onControlResult?.invoke(result ?: TapResult.Unavailable("未完成"))
                    }
                }
            }
        }
    }
}
