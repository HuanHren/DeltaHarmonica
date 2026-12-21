package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import com.huanhren.deltaharmonica.ui.theme.effectiveSurfaceEffects
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

internal class AmbientClock {
    private var lastFrame: Long? = null
    var elapsedMs by mutableLongStateOf(0L)
        private set

    fun frame(now: Long) {
        lastFrame?.let { elapsedMs += (now - it).coerceAtLeast(0) }
        lastFrame = now
    }

    fun pause() { lastFrame = null }
}

@Composable
internal fun Modifier.ambientLight(track: String?, playing: Boolean): Modifier {
    if (track == null || !effectiveSurfaceEffects().glass) return this
    val clock = remember { AmbientClock() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, playing) {
        if (playing) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    withInfiniteAnimationFrameMillis(clock::frame)
                    delay(32)
                }
            } finally {
                clock.pause()
            }
        }
    }
    val tint by animateColorAsState(coverAmbient(track), spring(1f, 1500f), label = "cover light")
    val colors = StudioTheme.colorScheme
    val accent = colors.primary
    val opacity = if (colors.background.luminance() < .2f) .16f else .095f
    return drawWithCache {
        val radius = (size.width * .74f).coerceAtLeast(1f)
        fun glow(color: Color) = Brush.radialGradient(
            listOf(color.copy(alpha = opacity), color.copy(alpha = 0f)), Offset.Zero, radius,
        )
        val cover = glow(tint)
        val theme = glow(accent)
        onDrawBehind {
            // Only invalidate drawing during playback. Neither gradient needs rebuilding each frame.
            val t = clock.elapsedMs * .00024
            val dx = cos(t).toFloat() * .26f
            val dy = sin(t).toFloat() * .13f
            translate(size.width * (.3f + dx), size.height * (.18f + dy)) {
                drawCircle(cover, radius, Offset.Zero)
            }
            translate(size.width * (.72f - dx), size.height * (.44f - dy)) {
                drawCircle(theme, radius, Offset.Zero)
            }
        }
    }
}
