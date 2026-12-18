package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.overlay.CalibrationOverlayService.Marker
import android.app.Service
import android.content.res.Configuration
import android.view.ViewConfiguration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.NoteAction
import com.huanhren.deltaharmonica.input.NoteActionType
import com.huanhren.deltaharmonica.input.DisplaySnapshot
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.currentPlaybackControls
import com.huanhren.deltaharmonica.ui.withStudioLocale
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal class OverlayCalibrationEditor(private val host: CalibrationOverlayService) {
    private var calibrationBackendAvailable = false
    private val markers = mutableMapOf<String, Marker>()
    private var holdDuration = 500L

    fun showPanel() {
        with(host) {
            val current = displaySnapshot(this)
            snapshot = current
            val style = overlayStyle()
            val editor = GameCalibrationPanel(
                style,
                onResize = windows::resizeCalibrationPanel,
                drag = windows::attachCalibrationDrag,
                actions = GameCalibrationPanel.Actions(
                    select = ::selectTarget,
                    nudge = ::nudgeTarget,
                    save = ::save,
                    recalibrate = ::recalibrate,
                    toggleMarkers = {
                        if (!saving && !calibrationTesting) {
                            shown = !shown
                            refreshMarkers()
                        }
                    },
                    confirmCoordinates = ::confirmCoordinates,
                    testTap = { touchController.testClick() },
                    testNote = { hold -> if (hold) touchController.testClick(holdDuration, NoteActionType.HOLD) else touchController.testClick(150L, NoteActionType.TAP) },
                    adjustDuration = {
                        holdDuration = (holdDuration + it).coerceIn(250L, 2000L)
                        updateCalibrationPanel()
                    },
                    sendRegion = touchController::requestRegion,
                    syncRegion = touchController::confirmRegion,
                    sendSemitone = touchController::requestSemitone,
                    syncSemitone = touchController::confirmSemitone,
                    resetState = {
                        if (!calibrationTesting) {
                            runtimeState = runtimeState.reset()
                            setCalibrationNotice(R.string.game_cal_state_reset)
                        }
                    },
                    close = {
                        if (!saving && !calibrationTesting) {
                            if (dirty) Toast.makeText(this, overlayText(R.string.game_cal_discarded), Toast.LENGTH_SHORT).show()
                            stopSelf()
                        }
                    },
                ),
            )
            calibrationPanel = editor
            panel = editor.view
            selected = selected?.takeIf { id -> layout?.targets.orEmpty().any { it.id == id } }
                ?: layout?.targets?.firstOrNull()?.id
            controlsCalibrated = sessions.controlsConfirmed
            calibrationAnchor = anchorStore.readCalibrationAnchor(current.size)
            val frame = windows.calibrationFrame(current, editor) ?: windows.fallbackCalibrationCapsule(current.size, editor)
            val lp = windows.params(frame.width, frame.height).apply { x = frame.left; y = frame.top }
            panelParams = lp
            updateServiceStatus()
            refreshMarkers()
            wm.addView(editor.view, lp)
            panelAttached = true
            markersNeedOrdering = false
            calibrationStatusJob?.cancel()
            calibrationStatusJob = scope.launch {
                launch { com.huanhren.deltaharmonica.accessibility.AccessibilityConnection.connected.collect { updateServiceStatus() } }
                launch { app.rootBackend.authorization.state.collect { updateServiceStatus() } }
                launch { app.rootBackend.sessionState.collect { updateServiceStatus() } }
            }
        }
    }

    fun acceptCalibrationDisplay(next: DisplaySnapshot) {
        with(host) {
            val before = snapshot
            val changed = before != null && before != next
            snapshot = next
            if (changed) {
                if (dirty) {
                    shown = false
                    calibrationNotice = overlayText(R.string.game_cal_display_changed)
                } else if (layout?.let { OverlayGeometry.compatible(it, next.size) } != true) {
                    calibrationNotice = overlayText(R.string.game_cal_display_mismatch)
                } else {
                    calibrationNotice = ""
                }
                if (before.size.orientation != next.size.orientation) {
                    calibrationAnchor = anchorStore.read("calibration", next.size) ?: calibrationAnchor
                }
            }
            windows.resizeCalibrationPanel()
            refreshMarkers()
        }
    }

    fun recalibrate() {
        with(host) {
            if (saving || calibrationTesting) return
            val current = snapshot ?: return
            val draft = layout ?: return
            if (!current.supported || current.size.orientation != draft.orientation) {
                setCalibrationNotice(R.string.game_cal_enter_game)
                return
            }
            layout = draft.copy(referenceDisplay = ReferenceDisplay(current.size.width, current.size.height))
            shown = true
            markDraft()
            refreshMarkers()
        }
    }

    fun markDraft() {
        with(host) {
            dirty = true
            controlsCalibrated = false
            sessions.controlsConfirmed = false
            calibrationNotice = ""
            calibrationResult = ""
        }
    }

    fun selectTarget(id: String) {
        with(host) {
            if (saving || calibrationTesting || selected == id) return
            val previous = selected
            selected = id
            previous?.let { markers[it]?.let { marker -> highlightMarker(marker.view, false) } }
            markers[id]?.let { highlightMarker(it.view, true) }
            calibrationResult = ""
            updateCalibrationPanel()
        }
    }

    fun nudgeTarget(dx: Int, dy: Int) {
        with(host) {
            val current = snapshot ?: return
            val draft = layout ?: return
            if (saving || calibrationTesting || !current.supported || !OverlayGeometry.compatible(draft, current.size)
                || displaySnapshot(this) != current) return
            val target = draft.targets.firstOrNull { it.id == selected } ?: return
            moveTarget(target.id, OverlayGeometry.nudgeTarget(target.position, current.size, dx, dy), current.size)
        }
    }

    fun moveTarget(id: String, position: NormalizedPoint, size: ScreenSize) {
        with(host) {
            val draft = layout ?: return
            if (draft.targets.none { it.id == id && it.position != position }) return
            layout = draft.copy(targets = draft.targets.map { if (it.id == id) it.copy(position = position) else it })
            markers[id]?.let { placeMarker(it, position, size) }
            markDraft()
            updateCalibrationPanel()
        }
    }

    fun placeMarker(marker: Marker, position: NormalizedPoint, size: ScreenSize) {
        with(host) {
            val lp = marker.params
            val markerSize = windows.dp(48)
            val origin = OverlayGeometry.windowOrigin(position, size, markerSize)
            val x = origin.x.roundToInt()
            val y = origin.y.roundToInt()
            if (lp.x == x && lp.y == y && lp.width == markerSize) return
            lp.x = x
            lp.y = y
            lp.width = markerSize
            lp.height = markerSize
            wm.updateViewLayout(marker.view, lp)
        }
    }

    fun highlightMarker(view: TextView, selected: Boolean) {
        with(host) {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) Color.rgb(0, 105, 175) else Color.rgb(21, 47, 64))
                setStroke(windows.dp(if (selected) 3 else 1), Color.WHITE)
            }
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun createMarker(id: String, position: NormalizedPoint, current: DisplaySnapshot): Marker {
        with(host) {
            val view = TextView(this).apply {
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setOnClickListener { selectTarget(id) }
            }
            val markerSize = windows.dp(48)
            val origin = OverlayGeometry.windowOrigin(position, current.size, markerSize)
            val lp = windows.params(markerSize, markerSize).apply { x = origin.x.roundToInt(); y = origin.y.roundToInt() }
            val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
            view.setOnTouchListener(object : View.OnTouchListener {
                private var startDisplay: DisplaySnapshot? = null
                private var downX = 0f
                private var downY = 0f
                private var startX = 0f
                private var startY = 0f
                private var dragging = false

                override fun onTouch(v: View, event: MotionEvent): Boolean {
                    val liveDisplay = snapshot ?: return true
                    if (saving || calibrationTesting) {
                        startDisplay = null
                        return true
                    }
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            startDisplay = liveDisplay
                            downX = event.rawX
                            downY = event.rawY
                            val target = layout?.targets?.firstOrNull { it.id == id } ?: return true
                            val start = OverlayGeometry.windowOrigin(target.position, liveDisplay.size, lp.width)
                            startX = start.x
                            startY = start.y
                            dragging = false
                        }
                        MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                            if (liveDisplay != startDisplay || event.pointerCount != 1) {
                                startDisplay = null
                                return true
                            }
                            val dx = event.rawX - downX
                            val dy = event.rawY - downY
                            if (!dragging && dx * dx + dy * dy >= touchSlop * touchSlop) {
                                dragging = true
                                selectTarget(id)
                            }
                            if (dragging) {
                                val target = OverlayGeometry.pointFromOrigin(ScreenPoint(startX + dx, startY + dy), liveDisplay.size, lp.width)
                                // Only move the window until UP. A cancelled gesture never edits the draft.
                                markers[id]?.let { placeMarker(it, target, liveDisplay.size) }
                                if (event.actionMasked == MotionEvent.ACTION_UP) moveTarget(id, target, liveDisplay.size)
                            }
                            if (event.actionMasked == MotionEvent.ACTION_UP) {
                                if (!dragging) v.performClick()
                                startDisplay = null
                            }
                        }
                        MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                            if (dragging && startDisplay == liveDisplay) {
                                val original = layout?.targets?.find { it.id == id }
                                if (original != null) markers[id]?.let { placeMarker(it, original.position, liveDisplay.size) }
                            }
                            startDisplay = null
                        }
                    }
                    return true
                }
            })
            wm.addView(view, lp)
            markersNeedOrdering = true
            return Marker(view, lp)
        }
    }

    fun refreshMarkers() {
        with(host) {
            val editor = calibrationPanel ?: return
            val draft = layout ?: return
            val current = snapshot ?: return
            val targets = if (current.supported && OverlayGeometry.compatible(draft, current.size)) draft.targets else emptyList()
            val ids = targets.map { it.id }.toSet()
            val obsolete = markers.keys.filterNot(ids::contains)
            obsolete.forEach { id -> markers.remove(id)?.let { wm.removeViewImmediate(it.view) } }
            targets.forEach { target ->
                val marker = markers[target.id] ?: if (shown) {
                    createMarker(target.id, target.position, current).also { markers[target.id] = it }
                } else return@forEach
                val label = editor.targetLabel(target)
                marker.view.text = label
                marker.view.contentDescription = withStudioLocale().getString(R.string.game_cal_target_marker, label)
                marker.view.visibility = if (shown) View.VISIBLE else View.GONE
                highlightMarker(marker.view, target.id == selected)
                placeMarker(marker, target.position, current.size)
            }
            orderMarkersBelowPanel()
            updateCalibrationPanel()
        }
    }

    fun orderMarkersBelowPanel() {
        with(host) {
            val view = calibrationPanel?.view ?: return
            if (!panelAttached || !markersNeedOrdering || activePanelDrag != null) return
            wm.removeViewImmediate(view)
            panelAttached = false
            wm.addView(view, panelParams)
            panelAttached = true
            markersNeedOrdering = false
        }
    }

    fun removeMarkers() {
        with(host) {
            while (markers.isNotEmpty()) {
                val (id, marker) = markers.entries.last()
                wm.removeViewImmediate(marker.view)
                markers.remove(id)
            }
            markersNeedOrdering = false
        }
    }

    fun updateServiceStatus() {
        with(host) {
            calibrationBackendAvailable = if (app.rootBackend.preferred) app.rootBackend.status().available
                else app.accessibilityBackend.status().available
            updateCalibrationPanel()
        }
    }

    fun updateCalibrationPanel() {
        with(host) {
            val editor = calibrationPanel ?: return
            val current = snapshot
            val draft = layout
            editor.update(GameCalibrationPanel.State(
                targets = draft?.targets.orEmpty(),
                selected = selected,
                display = current?.size,
                compatible = current?.supported == true && draft?.let { OverlayGeometry.compatible(it, current.size) } == true,
                draft = dirty,
                hasReference = draft?.referenceDisplay != null,
                shown = shown,
                coordinatesConfirmed = controlsCalibrated,
                busy = saving || calibrationTesting,
                duration = holdDuration,
                runtime = runtimeState,
                root = app.rootBackend.preferred,
                backendAvailable = calibrationBackendAvailable,
                notice = calibrationNotice,
                result = calibrationResult,
            ))
            windows.resizeCalibrationPanel()
        }
    }

    fun setCalibrationNotice(id: Int, vararg args: Any) {
        with(host) {
            calibrationNotice = withStudioLocale().getString(id, *args)
            updateCalibrationPanel()
        }
    }

    fun confirmCoordinates() {
        with(host) {
            val current = snapshot ?: return
            val draft = layout ?: return
            if (saving || calibrationTesting || dirty || draft.referenceDisplay == null || !current.supported ||
                !OverlayGeometry.compatible(draft, current.size) || displaySnapshot(this) != current) {
                setCalibrationNotice(R.string.game_cal_coordinates_needed)
                return
            }
            controlsCalibrated = true
            sessions.controlsConfirmed = true
            setCalibrationNotice(R.string.game_cal_coordinates_ack)
        }
    }

    fun save() {
        with(host) {
            if (saving || calibrationTesting || app.model.state.value.testing || !currentPlaybackControls().canStart) {
                setCalibrationNotice(R.string.game_cal_busy)
                return
            }
            val current = snapshot ?: return
            val draft = layout ?: return
            if (!current.supported || !OverlayGeometry.compatible(draft, current.size) || displaySnapshot(this) != current) {
                setCalibrationNotice(R.string.game_cal_display_mismatch)
                return
            }
            saving = true
            setCalibrationNotice(R.string.game_cal_busy)
            val saved = draft.copy(referenceDisplay = ReferenceDisplay(current.size.width, current.size.height),
                updatedAt = maxOf(System.currentTimeMillis(), draft.createdAt))
            scope.launch {
                try {
                    app.layouts.saveDraft(saved, attachedLayout)
                    layout = saved
                    attachedLayout = saved
                    dirty = false
                    sessions.controlsConfirmed = false
                    app.model.load()
                    setCalibrationNotice(R.string.game_cal_saved, saved.targets.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("DeltaCalibration", "Could not save game layout", e)
                    setCalibrationNotice(if (e is IllegalStateException) R.string.calibration_conflict else R.string.game_cal_save_error)
                } finally {
                    saving = false
                    updateCalibrationPanel()
                }
            }
        }
    }
}
