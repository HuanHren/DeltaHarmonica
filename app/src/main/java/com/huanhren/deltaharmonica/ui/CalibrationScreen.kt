package com.huanhren.deltaharmonica.ui

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.Text

@Composable
fun CalibrationScreen(
    state: AppUiState,
    activity: Activity,
    onSelect: (String) -> Unit,
    onMove: (String, NormalizedPoint) -> Unit,
    onNudge: (String, ScreenSize, Int, Int) -> Unit = { _, _, _, _ -> },
    onReset: (LayoutOrientation?) -> Unit,
    onSave: (ScreenSize) -> Unit,
    onBack: () -> Unit,
) {
    ImmersiveScreen(activity)
    var expanded by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var resetOpen by rememberSaveable { mutableStateOf(false) }
    ScreenCanvas(activity) { geometry ->
        val layout = state.draft
        val compatible = geometry != null && layout != null && geometry.display.supported &&
            geometry.display.size.orientation == layout.orientation
        val markers = if (compatible) layout.targets else emptyList()
        if (compatible) {
            markers.forEach { target ->
                key(target.id) {
                    TargetMarker(
                        target.copy(label = calibrationTargetLabel(target)),
                        geometry,
                        target.id == state.selectedId,
                        onSelect = { onSelect(target.id) },
                        onMove = if (state.saving) null else { point -> onMove(target.id, point) },
                    )
                }
            }
        }
        CalibrationCanvasPanel(
            geometry,
            markers,
            stringResource(R.string.calibration_title),
            expanded,
            onExpandedChange = { expanded = it; if (!it) advanced = false },
            onBack = onBack,
            backEnabled = !state.saving,
            tag = "calibration",
        ) {
            if (!compatible && layout != null) {
                val orientation = stringResource(
                    if (layout.orientation == LayoutOrientation.LANDSCAPE)
                        R.string.calibration_landscape
                    else R.string.calibration_portrait,
                )
                SupportingText(stringResource(R.string.calibration_need_orientation, orientation), error = true)
                if (geometry?.display?.supported == true) {
                    SecondaryAction(onClick = { resetOpen = true }, enabled = !state.saving) {
                        Text(stringResource(R.string.calibration_rearrange))
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                PrimaryButton(
                    stringResource(R.string.calibration_save),
                    { geometry?.let { onSave(it.display.size) } },
                    Modifier.testTag("calibration/save"),
                    enabled = compatible && !state.saving && !state.loading && !state.draftConflict && state.loadError == null,
                )
                if (compatible) SecondaryAction(onClick = { resetOpen = true }, enabled = !state.saving) {
                    Text(stringResource(R.string.calibration_default))
                }
            }
            SupportingText(
                calibrationStatus(state),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                error = state.draftConflict || state.loadError != null || state.message.startsWith("保存失败"),
            )
            if (markers.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StudioBadge(stringResource(R.string.calibration_legend_notes), accent = true)
                    StudioBadge(stringResource(R.string.calibration_legend_controls))
                }
                SupportingText(stringResource(R.string.calibration_align_markers, markers.size))
            }
            state.selected?.let { target ->
                val label = calibrationTargetLabel(target)
                SupportingText(stringResource(R.string.calibration_selected_target, label))
                SecondaryAction(
                    onClick = { advanced = !advanced },
                    modifier = Modifier.testTag("calibration/advanced"),
                ) {
                    Text(stringResource(if (advanced) R.string.calibration_advanced_hide else R.string.calibration_advanced))
                    ProductGlyph(
                        ProductIcon.Chevron,
                        StudioTheme.colorScheme.onSurface,
                        Modifier.rotate(if (advanced) -90f else 90f),
                    )
                }
                if (advanced) {
                    SupportingText(stringResource(R.string.calibration_target_position, label, target.position.x, target.position.y))
                    if (compatible) {
                        val displaySize = geometry.display.size
                        val point = Coordinates.toScreen(target.position, displaySize)
                        SupportingText(stringResource(R.string.calibration_pixels, point.x, point.y))
                        SectionTitle(stringResource(R.string.calibration_fine_nudge))
                        CalibrationNudgeRow(
                            axis = "X",
                            enabled = !state.saving,
                            describe = { delta -> stringResource(R.string.game_cal_nudge_x, delta) },
                            onNudge = { dx -> onNudge(target.id, displaySize, dx, 0) },
                        )
                        CalibrationNudgeRow(
                            axis = "Y",
                            enabled = !state.saving,
                            describe = { delta -> stringResource(R.string.game_cal_nudge_y, delta) },
                            onNudge = { dy -> onNudge(target.id, displaySize, 0, dy) },
                        )
                    }
                }
            }
        }
        ProductDialog(
            stringResource(R.string.calibration_restore_question),
            { resetOpen = false },
            stringResource(R.string.calibration_restore_draft),
            {
                if (!resetOpen || state.saving) return@ProductDialog
                resetOpen = false
                onReset(if (compatible) null else geometry?.display?.size?.orientation)
            },
            enabled = !state.saving,
            show = resetOpen && !state.saving,
        ) { SupportingText(stringResource(R.string.calibration_restore_detail)) }
    }
}

@Composable
private fun CalibrationNudgeRow(
    axis: String,
    enabled: Boolean,
    describe: @Composable (Int) -> String,
    onNudge: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.fine),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(axis, style = StudioTypography.labelLarge)
        listOf(-10, -1, 1, 10).forEach { delta ->
            val label = if (delta > 0) "+$delta" else "$delta"
            val spoken = describe(delta)
            SecondaryAction(
                onClick = { onNudge(delta) },
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { contentDescription = spoken },
            ) {
                Text(label, style = StudioTypography.value)
            }
        }
    }
}

@Composable
private fun calibrationStatus(state: AppUiState): String {
    if (state.draftConflict) return stringResource(R.string.calibration_conflict)
    state.loadError?.let { return stringResource(R.string.calibration_load_error, musicDiagnostic(it.substringAfter('：'))) }
    val label = when {
        state.saving -> R.string.calibration_saving
        state.loading -> R.string.calibration_loading
        state.message == "未保存" -> R.string.calibration_unsaved
        state.message == "已保存" -> R.string.calibration_saved
        state.message == "已恢复默认草稿 · 尚未保存" -> R.string.calibration_default_draft
        state.message.startsWith("保存失败：") ->
            return stringResource(R.string.calibration_save_error, musicDiagnostic(state.message.substringAfter('：')))
        state.message.isNotBlank() -> return musicDiagnostic(state.message)
        state.dirty -> R.string.calibration_dirty
        state.saved == null -> R.string.calibration_no_layout
        else -> R.string.calibration_layout_saved
    }
    return stringResource(label)
}
