package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.anim.folmeSpring

internal object MusicMotion {
    const val feedback = 130
    const val page = 280
    const val cover = 340
    const val dock = 240
    const val playerContainer = 320
    const val transport = 180
    const val navigation = 210
    const val navigationReturn = 240L
    const val navigationExit = 96

    fun pressSpring(pressed: Boolean): SpringSpec<Float> =
        if (pressed) folmeSpring(damping = 0.94f, response = 0.12f)
        else folmeSpring(damping = 0.80f, response = 0.24f)

    fun tabTrackSpring(): SpringSpec<Float> = folmeSpring(damping = 0.86f, response = 0.27f)

    fun tabColorSpring(): SpringSpec<Color> = folmeSpring(damping = 0.94f, response = 0.22f)

    fun tabOffsetSpring(): SpringSpec<IntOffset> =
        folmeSpring(damping = 0.92f, response = 0.26f, visibilityThreshold = IntOffset.VisibilityThreshold)

    fun tabFadeSpring(): SpringSpec<Float> = folmeSpring(damping = 0.96f, response = 0.20f)

    fun capsuleOffsetSpring(): SpringSpec<IntOffset> =
        folmeSpring(damping = 1f, response = 0.12f, visibilityThreshold = IntOffset.VisibilityThreshold)

    fun capsuleFadeSpring(): SpringSpec<Float> = folmeSpring(damping = 0.96f, response = 0.12f)

    // Move the toolbar ahead of the cover as the sheet rises.
    fun playerSlideSpring(): SpringSpec<IntOffset> =
        folmeSpring(damping = 0.94f, response = 0.23f, visibilityThreshold = IntOffset.VisibilityThreshold)

    fun gestureSettleSpring(): SpringSpec<Float> =
        folmeSpring(damping = 0.88f, response = 0.24f)

    fun sharedRectSpring(): SpringSpec<Rect> =
        folmeSpring(damping = 0.90f, response = 0.28f, visibilityThreshold = Rect.VisibilityThreshold)

    fun dockSizeSpring(): SpringSpec<IntSize> =
        folmeSpring(damping = 0.90f, response = 0.24f, visibilityThreshold = IntSize.VisibilityThreshold)

    fun floatingOffsetSpring(): SpringSpec<IntOffset> =
        folmeSpring(damping = 0.88f, response = 0.26f, visibilityThreshold = IntOffset.VisibilityThreshold)

    fun floatingDpSpring(): SpringSpec<Dp> =
        folmeSpring(damping = 0.88f, response = 0.26f, visibilityThreshold = Dp.VisibilityThreshold)

    fun transportMorphSpring(): SpringSpec<Float> = folmeSpring(damping = 0.86f, response = 0.20f)
}

private data class CoverPalette(val shadow: Color, val field: Color, val ink: Color)

private val palettes = listOf(
    CoverPalette(Color(0xFF152443), Color(0xFF536AA8), Color(0xFFCFDEFF)),
    CoverPalette(Color(0xFF3B2036), Color(0xFFAE5B75), Color(0xFFFFD5D2)),
    CoverPalette(Color(0xFF143A37), Color(0xFF41887C), Color(0xFFC8F1D6)),
    CoverPalette(Color(0xFF342847), Color(0xFF8669A9), Color(0xFFEBD8FF)),
    CoverPalette(Color(0xFF432D26), Color(0xFFB07448), Color(0xFFFFE0AB)),
    CoverPalette(Color(0xFF173541), Color(0xFF488491), Color(0xFFD4EDEF)),
)

private fun coverSeed(id: String): Int {
    val hash = id.hashCode() * 0x9E3779B9u.toInt()
    return hash xor (hash ushr 16)
}

private fun coverPalette(seed: Int) = palettes[(seed ushr 1) % palettes.size]
internal fun coverAmbient(id: String): Color = coverPalette(coverSeed(id)).field

@OptIn(ExperimentalSharedTransitionApi::class)
internal class CoverTransition(
    shared: SharedTransitionScope,
    visibility: AnimatedVisibilityScope,
    destinationOrigin: String,
) {
    val shared = shared
    val visibility = visibility
    val destinationOrigin = destinationOrigin
}

internal val LocalCoverTransition = staticCompositionLocalOf<CoverTransition?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.coverTransition(id: String, origin: String, part: String = "cover"): Modifier {
    val transition = LocalCoverTransition.current ?: return this
    val source = if (origin == "player") transition.destinationOrigin else origin
    if (part == "container" && source != "mini") return this
    return with(transition.shared) {
        val state = rememberSharedContentState(key = Triple(id, source, part))
        when (part) {
            "cover" -> sharedElement(state, transition.visibility,
                boundsTransform = { _, _ -> MusicMotion.sharedRectSpring() }, zIndexInOverlay = 1f)
            else -> sharedBounds(state, transition.visibility,
                boundsTransform = { _, _ -> MusicMotion.sharedRectSpring() },
                renderInOverlayDuringTransition = false)
        }
    }
}

// Titles stay in their own layout. Only the artwork and mini-player surface
// are shared, so different text sizes never draw over one another.
@Composable
internal fun Modifier.playerToolbarReveal(): Modifier {
    val cover = LocalCoverTransition.current ?: return this
    if (cover.destinationOrigin == "tab") return this
    val opacity by cover.visibility.transition.animateFloat(
        transitionSpec = {
            if (targetState == EnterExitState.Visible) tween(90, delayMillis = 112)
            else tween(64)
        },
        label = "player toolbar",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    return graphicsLayer { alpha = opacity }
}

@Composable
internal fun MusicArtwork(id: String, modifier: Modifier, corner: Dp = 10.dp, origin: String? = null) {
    val seed = coverSeed(id)
    val palette = coverPalette(seed)
    val layout = (seed ushr 17) % 3
    val facing = if (seed and 1 == 0) 1f else -1f
    val artwork = if (origin == null) modifier else Modifier.coverTransition(id, origin).then(modifier)
    Box(artwork.clip(RoundedCornerShape(corner)).drawWithCache {
        val unit = size.minDimension
        val backdrop = Brush.linearGradient(
            listOf(palette.field, lerp(palette.field, palette.shadow, .70f), palette.shadow),
            start = Offset(if (facing > 0) 0f else unit, 0f),
            end = Offset(if (facing > 0) unit else 0f, unit),
        )
        val metal = Brush.linearGradient(
            listOf(lerp(palette.ink, Color.White, .42f), palette.ink, lerp(palette.ink, palette.field, .62f)),
            start = Offset(.17f, .18f),
            end = Offset(.72f, .77f),
        )
        val tongues = FloatArray(12) { index ->
            .45f + ((seed ushr (index * 2)) and 7) * .055f
        }
        onDrawBehind {
            drawRect(backdrop)
            scale(unit, unit, pivot = Offset.Zero) {
                val highlight = palette.ink.copy(alpha = .19f)
                val pivot = Offset(.5f, .5f)
                when (layout) {
                    0 -> {
                        val orbit = Offset(.5f + facing * .14f, .39f)
                        drawCircle(palette.ink.copy(alpha = .12f), .39f, orbit)
                        repeat(4) { ring -> drawCircle(highlight, .28f + ring * .078f, orbit, style = Stroke(.004f)) }
                        rotate(-18f * facing, pivot) {
                            drawReedPlate(Offset(.14f, .34f), Size(.72f, .36f), palette, metal, tongues, rows = 2)
                        }
                    }
                    1 -> {
                        rotate(26f * facing, pivot) {
                            drawRect(highlight, Offset(.08f, .14f), Size(.84f, .72f))
                            repeat(6) { line ->
                                val x = .12f + line * .14f
                                drawLine(highlight, Offset(x, .03f), Offset(x, .97f), .004f)
                            }
                            drawReedPlate(Offset(.27f, .21f), Size(.46f, .58f), palette, metal, tongues, rows = 2, columns = 4)
                        }
                    }
                    else -> {
                        val bandX = if (facing > 0) .56f else .14f
                        drawRect(highlight, Offset(bandX, 0f), Size(.30f, 1f))
                        repeat(7) { line ->
                            val y = .12f + line * .125f
                            drawLine(highlight, Offset(.06f, y), Offset(.94f, y), .004f)
                        }
                        rotate(-34f * facing, pivot) {
                            drawReedPlate(Offset(.10f, .28f), Size(.66f, .19f), palette, metal, tongues, rows = 1)
                            drawReedPlate(Offset(.24f, .53f), Size(.66f, .19f), palette, metal, tongues, rows = 1, tongueOffset = 6)
                        }
                    }
                }
            }
        }
    })
}

private fun DrawScope.drawReedPlate(
    topLeft: Offset,
    size: Size,
    palette: CoverPalette,
    metal: Brush,
    tongues: FloatArray,
    rows: Int,
    columns: Int = 6,
    tongueOffset: Int = 0,
) {
    val corner = CornerRadius(.031f)
    drawRoundRect(palette.shadow.copy(alpha = .62f), topLeft + Offset(.008f, .019f), size, corner)
    drawRoundRect(metal, topLeft, size, corner)
    drawRoundRect(palette.ink.copy(alpha = .8f), topLeft, size, corner, style = Stroke(.004f))
    if (rows == 2) {
        val y = topLeft.y + size.height / 2f
        drawLine(palette.shadow.copy(alpha = .25f), Offset(topLeft.x + .055f, y),
            Offset(topLeft.x + size.width - .055f, y), .006f)
    }
    val slotWidth = (size.width - .14f) / columns
    val rowHeight = size.height / rows
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            val x = topLeft.x + .07f + slotWidth * (column + .21f)
            val y = topLeft.y + rowHeight * (row + .18f)
            val cavity = Size(slotWidth * .58f, rowHeight * .64f)
            val tongue = tongues[tongueOffset + row * columns + column]
            drawRoundRect(palette.shadow, Offset(x, y), cavity, CornerRadius(.008f))
            drawRoundRect(palette.ink, Offset(x + cavity.width * .23f, y + cavity.height * .13f),
                Size(cavity.width * .54f, cavity.height * tongue), CornerRadius(.004f))
        }
    }
    for (edge in listOf(.034f, size.width - .034f)) {
        val center = Offset(topLeft.x + edge, topLeft.y + size.height / 2f)
        drawCircle(palette.shadow, .013f, center)
        drawLine(palette.ink, center - Offset(.005f, .004f), center + Offset(.005f, .004f), .003f)
    }
}
