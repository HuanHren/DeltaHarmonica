package com.huanhren.deltaharmonica.ui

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
import androidx.compose.ui.draw.shadow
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
import com.huanhren.deltaharmonica.ui.theme.*
import top.yukonga.miuix.kmp.basic.Text

private val StudioTab.icon: ProductIcon
    get() = when (this) {
        StudioTab.HOME -> ProductIcon.Home
        StudioTab.LIBRARY -> ProductIcon.Library
        StudioTab.PLAYER -> ProductIcon.Play
        StudioTab.SETTINGS -> ProductIcon.Settings
    }

@Composable
internal fun FloatingStudioBar(tabs: List<StudioTab>, selected: StudioTab?, showLabels: Boolean,
                               modifier: Modifier = Modifier, onSelect: (StudioTab) -> Unit) {
    val palette = StudioTheme.colorScheme
    val animate = !LocalAppearance.current.reducedEffects
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val activeIndex = tabs.indexOf(selected)
    var dragSlot by remember(tabs) { mutableIntStateOf(-1) }
    val indicator = if (dragSlot >= 0) dragSlot else activeIndex
    val position by animateFloatAsState(indicator.coerceAtLeast(0).toFloat(), if (animate) tween(MusicMotion.navigation) else snap(), label = "studio-tab")
    val deck = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
    BoxWithConstraints(modifier.testTag("studio/capsule")
        .shadow(1.dp, deck)
        .studioSurface(deck).clip(deck)
        .pointerInput(tabs, rtl) {
            if (tabs.size > 1) detectHorizontalDragGestures(
                onDragStart = { dragSlot = studioTabAt(it.x, size.width.toFloat(), tabs.size, rtl) },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    dragSlot = studioTabAt(change.position.x, size.width.toFloat(), tabs.size, rtl)
                },
                onDragEnd = {
                    tabs.getOrNull(dragSlot)?.let(select)
                    dragSlot = -1
                },
                onDragCancel = { dragSlot = -1 },
            )
        }.selectableGroup().padding(4.dp)) {
        val slotWidth = maxWidth / tabs.size
        val height = Spacing.touchTarget + (if (showLabels) 6.dp else 0.dp)
        if (indicator >= 0) {
            Box(Modifier.offset(x = slotWidth * position).width(slotWidth).height(height),
                contentAlignment = Alignment.TopCenter) {
                Box(Modifier.width(24.dp).height(2.dp).background(palette.primary, ShapeTokens.pill))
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
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    ProductGlyph(tab.icon, tint, weight = if (index == indicator) 550f else 400f)
                    if (showLabels) Text(label, color = tint, style = StudioTypography.bodySmall,
                        fontWeight = if (index == indicator) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
