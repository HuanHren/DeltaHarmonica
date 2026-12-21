package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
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
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.Text

internal fun highlightCenter(position: Offset, size: Size): Offset =
    if (!position.isSpecified) size.center
    else Offset(position.x.coerceIn(0f, size.width), position.y.coerceIn(0f, size.height))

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
            val shape = ShapeTokens.pill
            val effects = effectiveSurfaceEffects()
            val page = LocalStudioBackdrop.current
            val liquid = effects.glass && page != null
            val margin = ((minOf(maxWidth, floatingWidth) - Spacing.touchTarget * tabs.size - 8.dp) / 2)
                .coerceIn(8.dp, 28.dp)
            Box(
                Modifier.widthIn(max = floatingWidth)
                    .fillMaxWidth()
                    .padding(horizontal = margin)
                    .padding(bottom = 12.dp)
                    .testTag("studio/bar-floating"),
            ) {
                StudioTabRow(
                    tabs,
                    selected,
                    showLabels,
                    height,
                    modifier = if (liquid) Modifier else Modifier.studioSurface(shape).clip(shape),
                    floating = true,
                    sideInset = 4.dp,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
internal fun StudioRail(selected: StudioTab?, showLabels: Boolean, onSelect: (StudioTab) -> Unit) {
    val palette = StudioTheme.colorScheme
    val motion = studioMotionEnabled()
    Column(
        Modifier.width(if (showLabels) 96.dp else 76.dp).fillMaxHeight()
            .background(palette.surface).testTag("studio/rail").selectableGroup()
            .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        StudioTab.entries.forEach { tab ->
            val active = tab == selected
            val label = stringResource(tab.labelRes())
            val ink by animateColorAsState(
                if (active) palette.primary else palette.onSurfaceSecondary,
                if (motion) tween(150) else snap(), label = "rail icon",
            )
            val surface by animateColorAsState(
                palette.primaryContainer.copy(alpha = if (active) 1f else 0f),
                if (motion) tween(150) else snap(), label = "rail selection",
            )
            Column(
                Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)
                    .testTag("nav/${tab.route}").clip(RoundedCornerShape(20.dp)).background(surface)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(tab) })
                    .semantics { if (!showLabels) contentDescription = label }
                    .padding(vertical = 12.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                ProductGlyph(tab.icon, ink, Modifier.size(24.dp), weight = if (active) 600f else 410f)
                if (showLabels) Text(label, color = ink, style = StudioTypography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    floating: Boolean = false,
    onSelect: (StudioTab) -> Unit,
) {
    val palette = StudioTheme.colorScheme
    val dark = palette.background.luminance() < 0.2f
    val animate = studioMotionEnabled()
    val effects = effectiveSurfaceEffects()
    val page = LocalStudioBackdrop.current
    val liquid = floating && effects.glass && page != null
    val icons = if (liquid) rememberLayerBackdrop() else null
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val activeIndex = tabs.indexOf(selected)
    var dragSlot by remember(tabs) { mutableIntStateOf(-1) }
    var dragProgress by remember(tabs) { mutableFloatStateOf(Float.NaN) }
    var light by remember { mutableStateOf(Offset(.5f, .5f)) }
    var pressedIndex by remember { mutableIntStateOf(-1) }
    var lastDown by remember { mutableLongStateOf(0L) }
    var expanded by remember { mutableStateOf(false) }
    // A quick tap may start and finish in a single frame. Let it lift the lens once,
    // without delaying the destination change or holding it open after a long drag.
    LaunchedEffect(lastDown, pressedIndex, liquid) {
        if (lastDown == 0L || !liquid) {
            expanded = false
            return@LaunchedEffect
        }
        expanded = true
        if (pressedIndex < 0) {
            val remaining = 100L - (android.os.SystemClock.uptimeMillis() - lastDown)
            if (remaining > 0L) kotlinx.coroutines.delay(remaining)
            expanded = false
        }
    }
    var speed by remember { mutableFloatStateOf(0f) }
    // A cancelled swipe can begin and end before Compose observes a dragging frame.
    var releaseCount by remember(tabs) { mutableIntStateOf(0) }
    val dragging = dragSlot >= 0
    val indicator = if (dragging) dragSlot else activeIndex
    val track = remember(tabs) { Animatable(activeIndex.coerceAtLeast(0).toFloat()) }
    val preview = if (liquid && pressedIndex >= 0) pressedIndex else activeIndex
    LaunchedEffect(track, preview, dragging, releaseCount, animate, liquid) {
        if (dragging) return@LaunchedEffect
        // Retain the finger position until the spring can take over without a jump.
        if (dragProgress.isFinite()) {
            track.snapTo(dragProgress)
            dragProgress = Float.NaN
        }
        val target = preview.coerceAtLeast(0).toFloat()
        if (liquid) track.animateTo(target, spring(1f, 1000f, .001f))
        else if (animate) track.animateTo(target, MusicMotion.tabTrackSpring())
        else track.snapTo(target)
    }
    val pressTarget = if (expanded && liquid) 78f / 56f else 1f
    val pillStretch by animateFloatAsState(
        targetValue = if (liquid) pressTarget else if (dragging && animate) 1.05f else 1f,
        animationSpec = if (liquid) spring(.6f, 250f, .001f) else if (animate) MusicMotion.pressSpring(dragging) else snap(),
        label = "studio-tab-stretch",
    )
    val pillHeightScale by animateFloatAsState(pressTarget,
        if (liquid) spring(.7f, 250f, .001f) else snap(), label = "studio-tab-height")
    val tension by animateFloatAsState(if (liquid && dragging) speed else 0f,
        if (liquid) spring(.5f, 300f, .01f) else snap(), label = "studio-tab-tension")
    val shine by animateFloatAsState(if (liquid && expanded) 1f else 0f,
        if (liquid) spring(1f, 1000f, .001f) else snap(), label = "studio-tab-light")
    val pillShape = if (showLabels) RoundedCornerShape(18.dp) else ShapeTokens.pill
    BoxWithConstraints(
        modifier.fillMaxWidth().height(height).testTag("studio/capsule")
            .pointerInput(tabs, rtl, sideInset, liquid) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val inset = sideInset.toPx().coerceAtMost((size.width - 1) / 2f)
                    val trackWidth = (size.width - 2 * inset).coerceAtLeast(1f)
                    fun lightAt(p: Offset) = Offset((p.x - inset) / trackWidth, p.y / size.height.coerceAtLeast(1))
                    lastDown = android.os.SystemClock.uptimeMillis()
                    pressedIndex = studioTabAt(down.position.x - inset, trackWidth, tabs.size, rtl)
                    light = lightAt(down.position)
                    var committed: StudioTab? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.singleOrNull()
                            if (change == null || change.id != down.id || change.isConsumed) {
                                event.changes.forEach { it.consume() }
                                break
                            }
                            if (!change.pressed) {
                                if (dragSlot >= 0) {
                                    change.consume()
                                    committed = tabs.getOrNull(dragSlot)
                                }
                                break
                            }
                            light = lightAt(change.position)
                            val travel = change.position - down.position
                            if (dragSlot < 0) {
                                when (dragAxis(travel.x, travel.y, viewConfiguration.touchSlop)) {
                                    null -> continue
                                    DragAxis.Vertical -> { change.consume(); break }
                                    DragAxis.Horizontal -> Unit
                                }
                            }
                            val x = change.position.x - inset
                            val elapsed = (change.uptimeMillis - change.previousUptimeMillis).coerceAtLeast(1)
                            speed = ((change.position.x - change.previousPosition.x) * 1000f / elapsed / trackWidth)
                                .coerceIn(-8f, 8f)
                            dragSlot = studioTabAt(x, trackWidth, tabs.size, rtl)
                            dragProgress = studioTabProgressAt(x, trackWidth, tabs.size, rtl)
                            change.consume()
                        }
                    } finally {
                        pressedIndex = -1
                        speed = 0f
                        if (dragSlot >= 0) {
                            dragSlot = -1
                            releaseCount++
                        }
                    }
                    committed?.let(select)
                }
            }
            .selectableGroup()
            .padding(horizontal = sideInset),
    ) {
        val slotWidth = maxWidth / tabs.size
        fun position() = if (dragProgress.isFinite()) dragProgress else track.value
        fun visualCenter(): Float {
            val fraction = (position() + .5f) / tabs.size
            return if (rtl) 1f - fraction else fraction
        }
        val scale = lensScale(pillStretch, pillHeightScale, tension)
        val lensWidth = slotWidth * scale.x
        val lensHeight = (height - 8.dp) * scale.y
        if (liquid) {
            Box(Modifier.align(Alignment.Center).requiredSize(maxWidth + sideInset * 2, height)
                .liquidBarBackground(page, effects.blur))
        }
        if (indicator >= 0 && !liquid) {
            Box(
                Modifier.offset {
                    IntOffset((slotWidth * position()).roundToPx(), 0)
                }.width(slotWidth).height(height).testTag("studio/indicator"),
                contentAlignment = Alignment.Center,
            ) {
                val pillWidth = (slotWidth - 12.dp).coerceIn(44.dp, if (showLabels) 74.dp else 56.dp)
                val pillHeight = (height - 10.dp).coerceIn(32.dp, if (showLabels) 48.dp else 40.dp)
                Box(
                    Modifier.size(pillWidth, pillHeight)
                        .graphicsLayer {
                            val scale = lensScale(pillStretch, pillHeightScale, tension)
                            scaleX = scale.x
                            scaleY = scale.y
                        }
                        .background(palette.primaryContainer.copy(alpha = if (dark) .78f else .88f), pillShape)
                        .border(1.dp, palette.primary.copy(alpha = if (dark) 0.28f else 0.16f), pillShape),
                )
            }
        }
        val inkLayer = if (icons != null && indicator >= 0) {
            Modifier.outsideLens(lensWidth, lensHeight, ::visualCenter).layerBackdrop(icons)
        } else Modifier
        Row(Modifier.fillMaxWidth().then(inkLayer)) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = index == indicator
                val label = stringResource(tab.labelRes())
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val pressScale by animateFloatAsState(
                    targetValue = if (pressed && animate && !liquid) 0.93f else 1f,
                    animationSpec = if (animate) MusicMotion.pressSpring(pressed) else snap(),
                    label = "studio-press",
                )
                val activeLift by animateFloatAsState(
                    targetValue = if (isSelected && animate && !liquid) 1.04f else 1f,
                    animationSpec = if (animate) MusicMotion.pressSpring(false) else snap(),
                    label = "studio-lift",
                )
                val tint by animateColorAsState(
                    targetValue = if (liquid) palette.onSurface else if (isSelected) palette.primary else palette.onSurfaceSecondary,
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
                        Modifier.size(if (liquid) 24.dp else 22.dp).graphicsLayer {
                            scaleX = activeLift
                            scaleY = activeLift
                        },
                        weight = if (isSelected || liquid) 600f else 410f,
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
        if (indicator >= 0 && icons != null && page != null) {
            Box(
                Modifier.offset { IntOffset((slotWidth * position()).roundToPx(), 0) }
                    .width(slotWidth).height(height).testTag("studio/indicator"),
                contentAlignment = Alignment.Center,
            ) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val trackWidth = slotWidth * tabs.size
                NavigationLens(page, icons, lensWidth, lensHeight, shine) {
                    with(density) {
                        Offset((light.x - visualCenter()) * trackWidth.toPx() + lensWidth.toPx() / 2,
                            (light.y - .5f) * height.toPx() + lensHeight.toPx() / 2)
                    }
                }
            }
        }
    }
}
