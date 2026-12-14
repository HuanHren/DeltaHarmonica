package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.Text

private val StudioTab.icon: ProductIcon
    get() = when (this) {
        StudioTab.HOME -> ProductIcon.Home
        StudioTab.LIBRARY -> ProductIcon.Library
        StudioTab.PLAYER -> ProductIcon.Play
        StudioTab.SETTINGS -> ProductIcon.Settings
    }

@Composable
internal fun StudioBottomBar(
    tabs: List<StudioTab>,
    selected: StudioTab?,
    showLabels: Boolean,
    height: Dp,
    style: NavigationStyle,
    modifier: Modifier = Modifier,
    onSelect: (StudioTab) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val floatingWidth = 468.dp
        val gutters = Spacing.small * 2
        val floatingMinimum = Spacing.touchTarget * tabs.size + gutters + 16.dp
        val docked = style == NavigationStyle.DOCKED || maxWidth.coerceAtMost(floatingWidth) < floatingMinimum
        if (docked) {
            val sideInset = ((maxWidth - Spacing.touchTarget * tabs.size) / 2).coerceIn(0.dp, 10.dp)
            Box(Modifier.fillMaxWidth().testTag("studio/bar-docked")) {
                NavigationBar(defaultWindowInsetsPadding = false, showDivider = true) {
                    StudioTabRow(tabs, selected, showLabels, height, sideInset = sideInset, onSelect = onSelect)
                }
            }
        } else {
            val shape = RoundedCornerShape(26.dp)
            Box(
                Modifier.widthIn(max = floatingWidth)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small)
                    .padding(bottom = Spacing.small)
                    .testTag("studio/bar-floating"),
            ) {
                StudioTabRow(
                    tabs,
                    selected,
                    showLabels,
                    height,
                    modifier = Modifier.studioSurface(shape).clip(shape),
                    sideInset = 6.dp,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
private fun StudioTabRow(
    tabs: List<StudioTab>,
    selected: StudioTab?,
    showLabels: Boolean,
    height: Dp,
    modifier: Modifier = Modifier,
    sideInset: Dp = 8.dp,
    onSelect: (StudioTab) -> Unit,
) {
    val palette = StudioTheme.colorScheme
    val dark = palette.background.luminance() < 0.2f
    val animate = studioMotionEnabled()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val activeIndex = tabs.indexOf(selected)
    var dragSlot by remember(tabs) { mutableIntStateOf(-1) }
    var dragProgress by remember(tabs) { mutableFloatStateOf(Float.NaN) }
    // A cancelled swipe can begin and end before Compose observes a dragging frame.
    var releaseCount by remember(tabs) { mutableIntStateOf(0) }
    val dragging = dragSlot >= 0
    val indicator = if (dragging) dragSlot else activeIndex
    val track = remember(tabs) { Animatable(activeIndex.coerceAtLeast(0).toFloat()) }
    LaunchedEffect(track, activeIndex, dragging, releaseCount, animate) {
        if (dragging) return@LaunchedEffect
        // Retain the finger position until the spring can take over without a jump.
        if (dragProgress.isFinite()) {
            track.snapTo(dragProgress)
            dragProgress = Float.NaN
        }
        val target = activeIndex.coerceAtLeast(0).toFloat()
        if (animate) track.animateTo(target, MusicMotion.tabTrackSpring())
        else track.snapTo(target)
    }
    val pillStretch by animateFloatAsState(
        targetValue = if (dragging && animate) 1.05f else 1f,
        animationSpec = if (animate) MusicMotion.pressSpring(dragging) else snap(),
        label = "studio-tab-stretch",
    )
    val pillShape = if (showLabels) RoundedCornerShape(18.dp) else ShapeTokens.pill
    BoxWithConstraints(
        modifier.fillMaxWidth().height(height).testTag("studio/capsule")
            .pointerInput(tabs, rtl, sideInset) {
                fun updateDrag(x: Float) {
                    val inset = sideInset.toPx().coerceAtMost((size.width - 1) / 2f)
                    val trackWidth = (size.width - 2 * inset).coerceAtLeast(1f)
                    dragSlot = studioTabAt(x - inset, trackWidth, tabs.size, rtl)
                    dragProgress = studioTabProgressAt(x - inset, trackWidth, tabs.size, rtl)
                }
                if (tabs.size > 1) detectHorizontalDragGestures(
                    onDragStart = { updateDrag(it.x) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateDrag(change.position.x)
                    },
                    onDragEnd = {
                        val target = tabs.getOrNull(dragSlot)
                        dragSlot = -1
                        releaseCount++
                        target?.let(select)
                    },
                    onDragCancel = {
                        dragSlot = -1
                        releaseCount++
                    },
                )
            }
            .selectableGroup()
            .padding(horizontal = sideInset),
    ) {
        val slotWidth = maxWidth / tabs.size
        if (indicator >= 0) {
            Box(
                Modifier.offset {
                    val position = if (dragProgress.isFinite()) dragProgress else track.value
                    IntOffset((slotWidth * position).roundToPx(), 0)
                }.width(slotWidth).height(height).testTag("studio/indicator"),
                contentAlignment = Alignment.Center,
            ) {
                val pillWidth = (slotWidth - 12.dp).coerceIn(44.dp, if (showLabels) 74.dp else 56.dp)
                val pillHeight = (height - 10.dp).coerceIn(32.dp, if (showLabels) 48.dp else 40.dp)
                Box(
                    Modifier.size(pillWidth, pillHeight)
                        .graphicsLayer { scaleX = pillStretch }
                        .background(palette.primaryContainer.copy(alpha = if (dark) 0.78f else 0.88f), pillShape)
                        .border(1.dp, palette.primary.copy(alpha = if (dark) 0.28f else 0.16f), pillShape),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = index == indicator
                val label = stringResource(tab.labelRes())
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val pressScale by animateFloatAsState(
                    targetValue = if (pressed && animate) 0.93f else 1f,
                    animationSpec = if (animate) MusicMotion.pressSpring(pressed) else snap(),
                    label = "studio-press",
                )
                val activeLift by animateFloatAsState(
                    targetValue = if (isSelected && animate) 1.04f else 1f,
                    animationSpec = if (animate) MusicMotion.pressSpring(false) else snap(),
                    label = "studio-lift",
                )
                val tint by animateColorAsState(
                    targetValue = if (isSelected) palette.primary else palette.onSurfaceSecondary,
                    animationSpec = if (animate) MusicMotion.tabColorSpring() else snap(),
                    label = "studio-tab-color",
                )
                Column(
                    Modifier.weight(1f).height(height).testTag("nav/${tab.route}").clip(pillShape)
                        .selectable(
                            selected = tab == selected,
                            interactionSource = interaction,
                            indication = if (animate) null else LocalIndication.current,
                            role = Role.Tab,
                            onClick = { select(tab) },
                        )
                        .semantics { if (!showLabels) contentDescription = label }
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                        },
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ProductGlyph(
                        tab.icon,
                        tint,
                        Modifier.size(22.dp).graphicsLayer {
                            scaleX = activeLift
                            scaleY = activeLift
                        },
                        weight = if (isSelected) 600f else 410f,
                    )
                    if (showLabels) {
                        Text(
                            label,
                            color = tint,
                            style = StudioTypography.bodySmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
