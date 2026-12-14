package com.huanhren.deltaharmonica.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import com.huanhren.deltaharmonica.ui.MusicMotion
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun Modifier.hyperPress(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
): Modifier {
    val animate = enabled && studioMotionEnabled()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && animate) pressedScale else 1f,
        animationSpec = if (animate) MusicMotion.pressSpring(pressed) else snap(),
        label = "hyper-press",
    )
    return graphicsLayer {
        if (scale != 1f) {
            scaleX = scale
            scaleY = scale
        }
    }
}

@Composable
internal fun TextAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = Spacing.touchTarget,
        minHeight = Spacing.touchTarget,
        insideMargin = PaddingValues(horizontal = Spacing.item, vertical = Spacing.fine),
        colors = ButtonDefaults.buttonColors(
            color = Color.Transparent,
            disabledColor = Color.Transparent,
            contentColor = colors.onSurface,
            disabledContentColor = colors.disabledOnSurface,
        ),
        content = content,
    )
}

@Composable
internal fun SecondaryAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = Spacing.touchTarget,
        minHeight = Spacing.touchTarget,
        content = content,
    )
}

/** Keeps the press, focus and hover state layer visible without interpolating it. */
internal data class ImmediateIndication(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        ImmediateIndicationNode(interactionSource, color)
}

private class ImmediateIndicationNode(
    private val interactions: InteractionSource,
    private val color: Color,
) : Modifier.Node(), DrawModifierNode {
    private val active = mutableSetOf<Interaction>()

    override fun onAttach() {
        coroutineScope.launch {
            interactions.interactions.collect { event ->
                val changed = when (event) {
                    is PressInteraction.Press, is HoverInteraction.Enter, is FocusInteraction.Focus -> active.add(event)
                    is PressInteraction.Release -> active.remove(event.press)
                    is PressInteraction.Cancel -> active.remove(event.press)
                    is HoverInteraction.Exit -> active.remove(event.enter)
                    is FocusInteraction.Unfocus -> active.remove(event.focus)
                    else -> false
                }
                if (changed) invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        active.clear()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (active.isNotEmpty()) drawRect(color)
    }
}
