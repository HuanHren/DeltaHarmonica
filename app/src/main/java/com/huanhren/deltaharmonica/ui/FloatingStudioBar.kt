package com.huanhren.deltaharmonica.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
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
internal fun StudioBottomBar(tabs: List<StudioTab>, selected: StudioTab?, showLabels: Boolean,
                             height: Dp, style: NavigationStyle, modifier: Modifier = Modifier,
                             onSelect: (StudioTab) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val floatingWidth = 460.dp
        val gutters = Spacing.small * 2
        val floatingMinimum = Spacing.touchTarget * tabs.size + gutters + 40.dp
        val docked = style == NavigationStyle.DOCKED || maxWidth.coerceAtMost(floatingWidth) < floatingMinimum
        if (docked) {
            val sideInset = ((maxWidth - Spacing.touchTarget * tabs.size) / 2).coerceIn(0.dp, 8.dp)
            NavigationBar(defaultWindowInsetsPadding = false, showDivider = true) {
                StudioTabRow(tabs, selected, showLabels, height, sideInset = sideInset, onSelect = onSelect)
            }
        } else {
            val effects = effectiveSurfaceEffects()
            Box(Modifier.widthIn(max = floatingWidth).fillMaxWidth().padding(horizontal = Spacing.small)
                .padding(bottom = Spacing.small)) {
                if (effects.glass || effects.blur) {
                    val shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
                    StudioTabRow(tabs, selected, showLabels, height,
                        modifier = Modifier.studioSurface(shape).clip(shape), onSelect = onSelect)
                } else {
                    FloatingNavigationBar(
                        horizontalOutSidePadding = 0.dp,
                        defaultWindowInsetsPadding = false,
                        showDivider = true,
                        shadowElevation = 0.dp,
                    ) {
                        StudioTabRow(tabs, selected, showLabels, height, onSelect = onSelect)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioTabRow(tabs: List<StudioTab>, selected: StudioTab?, showLabels: Boolean, height: Dp,
                         modifier: Modifier = Modifier, sideInset: Dp = 8.dp, onSelect: (StudioTab) -> Unit) {
    val palette = StudioTheme.colorScheme
    val animate = !LocalAppearance.current.reducedEffects && ValueAnimator.areAnimatorsEnabled()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val activeIndex = tabs.indexOf(selected)
    var dragSlot by remember(tabs) { mutableIntStateOf(-1) }
    val indicator = if (dragSlot >= 0) dragSlot else activeIndex
    val position by animateFloatAsState(indicator.coerceAtLeast(0).toFloat(), if (animate) tween(MusicMotion.navigation) else snap(), label = "studio-tab")
    val deck = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    BoxWithConstraints(modifier.fillMaxWidth().height(height).testTag("studio/capsule")
        .pointerInput(tabs, rtl, sideInset) {
            fun tabAt(x: Float): Int {
                val inset = sideInset.toPx().coerceAtMost((size.width - 1) / 2f)
                return studioTabAt(x - inset, size.width - 2 * inset, tabs.size, rtl)
            }
            if (tabs.size > 1) detectHorizontalDragGestures(
                onDragStart = { dragSlot = tabAt(it.x) },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    dragSlot = tabAt(change.position.x)
                },
                onDragEnd = {
                    tabs.getOrNull(dragSlot)?.let(select)
                    dragSlot = -1
                },
                onDragCancel = { dragSlot = -1 },
            )
        }.selectableGroup().padding(horizontal = sideInset)) {
        val slotWidth = maxWidth / tabs.size
        if (indicator >= 0) {
            Box(Modifier.offset(x = slotWidth * position).width(slotWidth).height(height),
                contentAlignment = Alignment.Center) {
                val pillWidth = (slotWidth - 8.dp).coerceIn(44.dp, 88.dp)
                val pillHeight = (height - 8.dp).coerceAtLeast(28.dp)
                Box(Modifier.size(pillWidth, pillHeight)
                    .background(palette.primaryContainer.copy(alpha = 0.88f), deck)) {
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)
                        .size(18.dp, 2.5.dp).background(palette.primary, ShapeTokens.pill))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, tab ->
                val label = stringResource(tab.labelRes())
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val pressScale by animateFloatAsState(if (pressed && animate) .95f else 1f,
                    if (animate) tween(MusicMotion.feedback) else snap(), label = "studio-press")
                val tint by animateColorAsState(if (index == indicator) palette.primary else palette.onSurfaceSecondary,
                    if (animate) tween(MusicMotion.navigation) else snap(), label = "studio-tab color")
                Column(Modifier.weight(1f).height(height).testTag("nav/${tab.route}").clip(deck)
                    .selectable(tab == selected, interactionSource = interaction, indication = null,
                        role = Role.Tab, onClick = { select(tab) })
                    .semantics { if (!showLabels) contentDescription = label }
                    .graphicsLayer { scaleX = pressScale; scaleY = pressScale },
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    ProductGlyph(tab.icon, tint, weight = if (index == indicator) 550f else 400f)
                    if (showLabels) Text(label, color = tint, style = StudioTypography.bodySmall,
                        fontWeight = if (index == indicator) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
