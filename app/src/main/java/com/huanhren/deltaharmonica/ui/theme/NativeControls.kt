package com.huanhren.deltaharmonica.ui.theme

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import com.huanhren.deltaharmonica.ui.MusicMotion
import com.huanhren.deltaharmonica.ui.highlightCenter
import kotlinx.coroutines.Job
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
        onClick = withTapFeedback(onClick),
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
        onClick = withTapFeedback(onClick),
        modifier = modifier,
        enabled = enabled,
        minWidth = Spacing.touchTarget,
        minHeight = Spacing.touchTarget,
        indication = studioPressIndication(),
        content = content,
    )
}

@Composable
internal fun studioPressIndication(color: Color = StudioTheme.colorScheme.onSurface) =
    if (effectiveSurfaceEffects().glass) StudioIndication(color, radial = true)
    else LocalIndication.current

/** The same focus and hover layer stays available when motion is disabled. */
internal data class StudioIndication(private val color: Color, private val radial: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        StudioIndicationNode(interactionSource, color, radial)
}

private class StudioIndicationNode(
    private val interactions: InteractionSource,
    private val color: Color,
    private val radial: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val active = mutableSetOf<Interaction>()
    private var origin = Offset.Unspecified
    private var strength = 0f
    private var fade: Job? = null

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
                if (!changed) return@collect
                if (radial && event is PressInteraction) {
                    fade?.cancel()
                    val press = active.lastOrNull { it is PressInteraction.Press } as? PressInteraction.Press
                    if (press != null) {
                        origin = press.pressPosition
                        strength = 1f
                    } else {
                        fade = launch {
                            animate(strength, 0f, animationSpec = tween(MusicMotion.feedback)) { value, _ ->
                                strength = value
                                invalidateDraw()
                            }
                        }
                    }
                }
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        fade?.cancel()
        strength = 0f
        active.clear()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (active.any { !radial || it !is PressInteraction.Press }) drawRect(color, alpha = .12f)
        if (strength > 0f && size.minDimension > 0f) {
            drawRect(Color.Black, alpha = .06f * strength)
            drawRect(Brush.radialGradient(
                listOf(color.copy(alpha = .12f), color.copy(alpha = 0f)),
                center = highlightCenter(origin, size), radius = size.maxDimension * 1.2f,
            ), alpha = strength)
        }
    }
}
