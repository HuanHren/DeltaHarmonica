package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.core.animateDpAsState
import com.huanhren.deltaharmonica.ui.theme.studioMotionEnabled
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.huanhren.deltaharmonica.ui.theme.LocalAppearance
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
    val width = (geometry.size.width - left - safe.getRight(density, direction) - margin).coerceAtLeast(1)
    val height = (geometry.size.height - top - safe.getBottom(density) - margin).coerceAtLeast(1)
    val bounds = CalibrationPanelFrame(left, top, width, height)
    val points = remember(geometry, targets) {
        targets.map { Coordinates.toLocal(it.position, geometry.origin, geometry.display.size) }
    }
    var cornerIndex by rememberSaveable { mutableIntStateOf(0) }
    val preferred = remember(bounds, cornerIndex) {
        when (cornerIndex % 4) {
            1 -> ScreenPoint((bounds.right - 1).toFloat(), bounds.top.toFloat())
            2 -> ScreenPoint((bounds.right - 1).toFloat(), (bounds.bottom - 1).toFloat())
            3 -> ScreenPoint(bounds.left.toFloat(), (bounds.bottom - 1).toFloat())
            else -> ScreenPoint(bounds.left.toFloat(), bounds.top.toFloat())
        }
    }
    val headerRowPx = with(density) {
        maxOf(touch, (44.dp * density.fontScale.coerceAtLeast(1f))).roundToPx()
    }
    // Always guarantee a docked fallback frame if markers leave no gap, so the user can never be locked out of Save.
    val expandedFrame = with(density) {
        val preferredWidthPx = 368.dp.roundToPx().coerceAtMost(bounds.width)
        val minWidthPx = (touch * 4).roundToPx().coerceAtMost(bounds.width)
        val minHeightPx = (headerRowPx * 2).coerceAtMost(bounds.height)
        val maxHeightPx = minOf(460.dp.roundToPx(), (bounds.height * 0.86f).toInt().coerceAtLeast(minHeightPx))
        placeCalibrationPanel(
            bounds, preferredWidthPx, minWidthPx, minHeightPx,
            maxHeightPx, points, 26.dp.roundToPx(), preferred,
        ) ?: dockedCornerFrame(bounds, preferredWidthPx, maxHeightPx, cornerIndex)
    }
    val collapsedFrame = with(density) {
        val preferredWidthPx = 264.dp.roundToPx().coerceAtMost(bounds.width)
        val minWidthPx = (touch * 3).roundToPx().coerceAtMost(bounds.width)
        val collapsedHeightPx = headerRowPx.coerceAtMost(bounds.height)
        placeCalibrationPanel(
            bounds, preferredWidthPx, minWidthPx, collapsedHeightPx,
            collapsedHeightPx, points, 26.dp.roundToPx(), preferred,
        ) ?: dockedCornerFrame(bounds, preferredWidthPx, collapsedHeightPx, cornerIndex)
    }
    val showExpanded = expanded
    val frame = if (showExpanded) expandedFrame else collapsedFrame
    val animate = studioMotionEnabled()
    val animatedOffset by animateIntOffsetAsState(
        targetValue = IntOffset(frame.left, frame.top),
        animationSpec = if (animate) MusicMotion.floatingOffsetSpring() else snap(),
        label = "calibration-panel-offset",
    )
    val animatedWidth by animateDpAsState(
        targetValue = with(density) { frame.width.toDp() },
        animationSpec = if (animate) MusicMotion.floatingDpSpring() else snap(),
        label = "calibration-panel-width",
    )
    val animatedCorner by animateDpAsState(
        targetValue = if (showExpanded) ShapeTokens.cardRadius else 28.dp,
        animationSpec = if (animate) MusicMotion.floatingDpSpring() else snap(),
        label = "calibration-panel-corner",
    )
    val shape = RoundedCornerShape(animatedCorner)
    val colors = StudioTheme.colorScheme
    Surface(
        modifier = Modifier.align(AbsoluteAlignment.TopLeft)
            .absoluteOffset { animatedOffset }
            .width(animatedWidth)
            .heightIn(max = with(density) { frame.height.toDp() })
            .border(1.dp, colors.outline.copy(alpha = 0.35f), shape)
            .testTag("$tag/panel"),
        shape = shape,
        color = colors.surface,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = touch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val backLabel = stringResource(R.string.action_back)
                IconButton(
                    onClick = onBack,
                    enabled = backEnabled,
                    minWidth = touch,
                    minHeight = touch,
                    modifier = Modifier.semantics { contentDescription = backLabel },
                ) {
                    ProductGlyph(ProductIcon.Back, colors.onSurface)
                }
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = StudioTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val moveCornerLabel = stringResource(R.string.calibration_move_panel)
                IconButton(
                    onClick = { cornerIndex = (cornerIndex + 1) % 4 },
                    minWidth = touch,
                    minHeight = touch,
                    modifier = Modifier.testTag("$tag/move-corner")
                        .semantics { contentDescription = moveCornerLabel },
                ) {
                    ProductGlyph(ProductIcon.Overlay, colors.onSurfaceSecondary)
                }
                val label = stringResource(if (showExpanded) R.string.calibration_collapse else R.string.calibration_show)
                IconButton(
                    onClick = { onExpandedChange(!showExpanded) },
                    minWidth = touch,
                    minHeight = touch,
                    modifier = Modifier.testTag(if (showExpanded) "$tag/collapse" else "$tag/expand")
                        .semantics { contentDescription = label },
                ) {
                    ProductGlyph(
                        ProductIcon.Chevron,
                        colors.onSurface,
                        Modifier.rotate(if (showExpanded) -90f else 90f),
                    )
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

private fun dockedCornerFrame(
    bounds: CalibrationPanelFrame,
    width: Int,
    height: Int,
    cornerIndex: Int,
): CalibrationPanelFrame {
    val w = width.coerceIn(1, bounds.width)
    val h = height.coerceIn(1, bounds.height)
    val left = if (cornerIndex % 4 == 1 || cornerIndex % 4 == 2) bounds.right - w else bounds.left
    val top = if (cornerIndex % 4 == 2 || cornerIndex % 4 == 3) bounds.bottom - h else bounds.top
    return CalibrationPanelFrame(left, top, w, h)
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
