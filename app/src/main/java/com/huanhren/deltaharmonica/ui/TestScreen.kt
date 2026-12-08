package com.huanhren.deltaharmonica.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.input.DisplaySnapshot
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.model.Coordinates
import com.huanhren.deltaharmonica.model.TouchTarget
import com.huanhren.deltaharmonica.ui.theme.*
import kotlin.math.hypot
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference

@Composable
fun TestScreen(state: AppUiState, activity: Activity,
               onTest: (String, DisplaySnapshot, () -> DisplaySnapshot) -> Unit,
               onHit: (String?) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
    ImmersiveScreen(activity)
    val currentCancel by rememberUpdatedState(onCancel)
    DisposableEffect(Unit) { onDispose { currentCancel() } }
    BackHandler { onCancel(); onBack() }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val radius = with(LocalDensity.current) { 28.dp.toPx() }
    ScreenCanvas(activity) { geometry ->
        val layout = state.saved
        val targets = layout?.targets.orEmpty()
        val selected = targets.firstOrNull { it.id == selectedId } ?: targets.firstOrNull()
        val compatible = layout != null && geometry != null && geometry.display.supported &&
            layout.orientation == geometry.display.size.orientation
        val markers = if (compatible) targets else emptyList()
        if (geometry != null && layout != null && compatible) {
            Box(Modifier.fillMaxSize().pointerInput(state.testing, geometry, layout) {
                if (state.testing) detectTapGestures { local ->
                    val nearest = layout.targets.minByOrNull { target ->
                        val center = Coordinates.toLocal(target.position, geometry.origin, geometry.display.size)
                        hypot(local.x - center.x, local.y - center.y)
                    }
                    val hit = nearest?.takeIf {
                        val center = Coordinates.toLocal(it.position, geometry.origin, geometry.display.size)
                        hypot(local.x - center.x, local.y - center.y) <= radius
                    }
                    onHit(hit?.label)
                }
            }) {
                markers.forEach { target ->
                    key(target.id) { TargetMarker(target.copy(label = calibrationTargetLabel(target)), geometry, target.id == selected?.id) }
                }
            }
        }
        val testMessage = touchTestMessage(state.testMessage, selected)
        if (state.testing) {
            Text(testMessage, color = Color.White, style = StudioTheme.typography.labelLarge,
                modifier = Modifier.safeDrawingPadding().padding(Spacing.card))
        } else {
            CalibrationCanvasPanel(
                geometry, markers, stringResource(R.string.touch_test_title), expanded,
                onExpandedChange = { expanded = it }, onBack = { onCancel(); onBack() }, tag = "input-test",
            ) {
                when {
                    layout == null -> SupportingText(stringResource(R.string.calibration_no_layout))
                    !compatible -> SupportingText(stringResource(R.string.touch_test_orientation), error = true)
                }
                PrimaryButton(
                    stringResource(R.string.touch_test_start),
                    {
                        if (geometry != null && selected != null) onTest(selected.id, geometry.display) { displaySnapshot(activity) }
                    },
                    enabled = compatible && selected != null && state.canTestSelectedInput,
                )
                if (selected != null) {
                    OverlayDropdownPreference(
                        targets.map { calibrationTargetLabel(it) },
                        targets.indexOf(selected),
                        stringResource(R.string.game_cal_choose_target),
                        onSelectedIndexChange = { index -> selectedId = targets[index].id },
                    )
                }
                SectionTitle(stringResource(R.string.calibration_test_result))
                SupportingText(testMessage)
                Text(touchHitMessage(state.hitMessage, targets),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = StudioTheme.typography.titleMedium)
                SupportingText(stringResource(R.string.music_backend_status, backendLabel(state.selectedBackend),
                    musicBackendStatus(state.selectedBackendStatus?.message)))
                SupportingText(stringResource(R.string.touch_test_help))
            }
        }
    }
}

@Composable
private fun touchTestMessage(message: String, target: TouchTarget?): String {
    val label = when (message) {
        "尚未测试" -> R.string.touch_test_not_run
        "请使用布局对应方向的全屏主显示屏" -> R.string.touch_test_orientation
        "屏幕配置变化，测试已取消" -> R.string.touch_test_display_changed
        "Root 触摸已派发 · 请核对下方实际命中" -> R.string.touch_test_root_dispatched
        "系统手势完成 · 请核对下方实际命中" -> R.string.touch_test_system_done
        "系统取消了手势" -> R.string.touch_test_system_cancelled
        "系统拒绝了手势" -> R.string.touch_test_system_rejected
        "等待系统回调超时" -> R.string.touch_test_system_timeout
        "已有手势正在执行" -> R.string.touch_test_system_busy
        "测试已取消" -> R.string.touch_test_cancelled
        else -> null
    }
    if (label != null) return stringResource(label)
    val countdown = message.substringBefore(" 秒后测试 ").toIntOrNull()
    return if (countdown != null && target != null) stringResource(R.string.touch_test_countdown, countdown, calibrationTargetLabel(target))
    else musicBackendStatus(message)
}

@Composable
private fun touchHitMessage(message: String, targets: List<TouchTarget>): String = when {
    message == "尚未收到测试触摸" -> stringResource(R.string.touch_test_no_touch)
    message == "等待测试触摸…" -> stringResource(R.string.touch_test_wait)
    message == "测试期间收到触摸，但未命中目标" -> stringResource(R.string.touch_test_missed)
    message.startsWith("测试期间收到触摸：") -> {
        val original = message.substringAfter('：')
        val label = targets.find { it.label == original }?.let { calibrationTargetLabel(it) } ?: original
        stringResource(R.string.touch_test_detected, label)
    }
    else -> musicDiagnostic(message)
}
