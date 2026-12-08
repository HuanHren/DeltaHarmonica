package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.model.Coordinates
import com.huanhren.deltaharmonica.model.ScreenPoint
import com.huanhren.deltaharmonica.model.TouchTarget
import com.huanhren.deltaharmonica.ui.theme.ShapeTokens
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun BoxScope.CalibrationCanvasPanel(
    geometry: CanvasGeometry?,
    targets: List<TouchTarget>,
    title: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (geometry == null) return
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val touch = Spacing.touchTarget
    val safe = WindowInsets.safeDrawing
    val margin = with(density) { Spacing.small.roundToPx() }
    val left = safe.getLeft(density, direction) + margin
    val top = safe.getTop(density) + margin
    val width = geometry.size.width - left - safe.getRight(density, direction) - margin
    val height = geometry.size.height - top - safe.getBottom(density) - margin
    val bounds = CalibrationPanelFrame(left, top, width, height)
    val points = remember(geometry, targets) {
        targets.map { Coordinates.toLocal(it.position, geometry.origin, geometry.display.size) }
    }
    val preferred = ScreenPoint(left.toFloat(), top.toFloat())
    val expandedFrame = with(density) {
        placeCalibrationPanel(bounds, 352.dp.roundToPx(), (touch * 4).roundToPx(), (touch * 2).roundToPx(),
            440.dp.roundToPx(), points, 28.dp.roundToPx(), preferred)
    }
    val showExpanded = expanded && expandedFrame != null
    val frame = (if (showExpanded) expandedFrame else with(density) {
        placeCalibrationPanel(bounds, 236.dp.roundToPx(), (touch * 3).roundToPx(), touch.roundToPx(),
            touch.roundToPx(), points, 28.dp.roundToPx(), preferred)
    }) ?: return
    Surface(
        modifier = Modifier.align(AbsoluteAlignment.TopLeft)
            .absoluteOffset { IntOffset(frame.left, frame.top) }
            .width(with(density) { frame.width.toDp() })
            .heightIn(max = with(density) { frame.height.toDp() })
            .testTag("$tag/panel"),
        shape = if (showExpanded) ShapeTokens.card else ShapeTokens.pill,
        color = StudioTheme.colorScheme.surface,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = touch), verticalAlignment = Alignment.CenterVertically) {
                val backLabel = stringResource(R.string.action_back)
                IconButton(
                    onClick = onBack,
                    enabled = backEnabled,
                    minWidth = touch,
                    minHeight = touch,
                    modifier = Modifier.semantics { contentDescription = backLabel },
                ) {
                    ProductGlyph(ProductIcon.Back, StudioTheme.colorScheme.onSurface)
                }
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = StudioTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val label = stringResource(when {
                    expandedFrame == null -> R.string.calibration_panel_no_space
                    showExpanded -> R.string.calibration_collapse
                    else -> R.string.calibration_show
                })
                IconButton(
                    onClick = { onExpandedChange(!showExpanded) },
                    enabled = expandedFrame != null,
                    minWidth = touch,
                    minHeight = touch,
                    modifier = Modifier.testTag(if (showExpanded) "$tag/collapse" else "$tag/expand")
                        .semantics { contentDescription = label },
                ) {
                    ProductGlyph(ProductIcon.Chevron, StudioTheme.colorScheme.onSurface,
                        Modifier.rotate(if (showExpanded) -90f else 90f))
                }
            }
            if (showExpanded) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(start = Spacing.item, end = Spacing.item, bottom = Spacing.item),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun calibrationTargetLabel(target: TouchTarget): String {
    val note = target.id.takeIf { it.startsWith("NOTE_") }?.substringAfter("NOTE_")?.toIntOrNull()
    val alias = target.label.takeIf { it.startsWith("NOTE_") }?.substringAfter("NOTE_")?.toIntOrNull()
    return when {
        alias != null -> stringResource(R.string.overlay_key, alias)
        note != null && target.label == "Key $note" -> stringResource(R.string.overlay_key, note)
        else -> musicTarget(target)
    }
}
