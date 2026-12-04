package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object MusicMotion {
    const val feedback = 130
    const val page = 280
    const val cover = 380
    const val dock = 260
    const val playerContainer = 360
    const val transport = 180
    const val navigation = 210
    const val navigationReturn = 130L
    const val navigationExit = 96
}

private data class CoverPalette(val shadow: Color, val field: Color, val ink: Color)

private val palettes = listOf(
    CoverPalette(Color(0xFF122549), Color(0xFF316A9E), Color(0xFFB1DDFF)),
    CoverPalette(Color(0xFF332139), Color(0xFF974E6F), Color(0xFFFFC5C7)),
    CoverPalette(Color(0xFF143737), Color(0xFF2B7471), Color(0xFFBBF1D5)),
    CoverPalette(Color(0xFF422841), Color(0xFF775091), Color(0xFFF2C9F9)),
    CoverPalette(Color(0xFF5A321B), Color(0xFFAD6F3B), Color(0xFFFBE2B3)),
    CoverPalette(Color(0xFF183444), Color(0xFF497C89), Color(0xFFC9E6E7)),
)

private fun coverIndex(id: String) = id.hashCode().ushr(1) % palettes.size
internal fun coverAmbient(id: String): Color = palettes[coverIndex(id)].field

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
                boundsTransform = { _, _ -> tween(MusicMotion.cover, easing = FastOutSlowInEasing) }, zIndexInOverlay = 1f)
            "container" -> sharedBounds(state, transition.visibility,
                boundsTransform = { _, _ -> tween(MusicMotion.playerContainer, easing = FastOutSlowInEasing) },
                renderInOverlayDuringTransition = false)
            else -> sharedBounds(state, transition.visibility,
                enter = fadeIn(tween(MusicMotion.feedback, delayMillis = 225)),
                exit = fadeOut(tween(105)),
                boundsTransform = { _, _ -> tween(MusicMotion.cover, easing = FastOutSlowInEasing) }, zIndexInOverlay = 1f)
        }
    }
}

@Composable
internal fun Modifier.playerControlsTransition(): Modifier {
    val transition = LocalCoverTransition.current ?: return this
    when (transition.destinationOrigin) {
        "mini", "list", "recent" -> Unit
        else -> return this
    }
    return with(transition.visibility) {
        animateEnterExit(
            enter = fadeIn(tween(MusicMotion.feedback, delayMillis = 200)),
            exit = fadeOut(tween(100)),
            label = "player controls",
        )
    }
}

@Composable
internal fun MusicArtwork(id: String, modifier: Modifier, corner: Dp = 7.dp, origin: String? = null) {
    val palette = palettes[coverIndex(id)]
    val seed = id.hashCode()
    val angle = if (seed and 1 == 0) -18f else 72f
    val artwork = if (origin == null) modifier else Modifier.coverTransition(id, origin).then(modifier)
    Box(artwork.clip(RoundedCornerShape(corner)).drawWithCache {
        val unit = size.minDimension
        val plate = Offset((size.width - unit * .75f) / 2f, (size.height - unit * .52f) / 2f)
        val plateSize = Size(unit * .75f, unit * .52f)
        val gaskets = listOf(
            Offset(.075f, .09f), Offset(.675f, .09f),
            Offset(.075f, .43f), Offset(.675f, .43f),
        )
        val tongues = FloatArray(10) { index ->
            unit * (.072f + (index % 5) * .006f + ((seed ushr (index * 2)) and 3) * .007f)
        }
        onDrawBehind {
            drawRect(palette.shadow)
            rotate(angle) {
                drawRoundRect(palette.ink, plate, plateSize, CornerRadius(unit * .045f))
                drawRoundRect(palette.field, plate + Offset(unit * .014f, unit * .014f),
                    Size(plateSize.width - unit * .028f, plateSize.height - unit * .028f), CornerRadius(unit * .037f))
                drawRect(palette.shadow.copy(alpha = .3f), plate + Offset(unit * .06f, unit * .247f),
                    Size(unit * .63f, unit * .026f))
                gaskets.forEach { point ->
                    val center = plate + point * unit
                    drawCircle(palette.shadow, unit * .032f, center)
                    drawLine(palette.ink, center - Offset(unit * .011f, unit * .011f),
                        center + Offset(unit * .011f, unit * .011f), unit * .009f)
                }
                tongues.forEachIndexed { index, length ->
                    val x = unit * (.15f + index % 5 * .10f)
                    val y = unit * if (index < 5) .077f else .296f
                    val slot = plate + Offset(x, y)
                    drawRoundRect(palette.shadow, slot, Size(unit * .065f, unit * .147f), CornerRadius(unit * .014f))
                    drawRoundRect(palette.ink,
                        slot + Offset(unit * .015f, unit * .013f), Size(unit * .035f, length),
                        CornerRadius(unit * .008f))
                }
            }
        }
    })
}
