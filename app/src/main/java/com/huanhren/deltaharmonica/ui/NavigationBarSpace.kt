package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

internal fun visibleNavigationPixels(height: Int, hiddenFraction: Float): Int =
    height - (height * hiddenFraction.coerceIn(0f, 1f)).roundToInt()

// Move the inset from outside the scroll viewport to the end of the scrolling content.
// Each pixel gained by the viewport also extends the tail, so maxScroll stays constant.
// PaddingValues is read during measurement and doesn't recompose the page on each frame.
internal class NavigationBarSpace(
    private val heightPx: Int,
    private val density: Density,
    private val hiddenFraction: State<Float>,
    private val overlay: Boolean = false,
) {
    val height = with(density) { heightPx.toDp() }
    private val visiblePx get() = visibleNavigationPixels(heightPx, hiddenFraction.value)

    val visible: PaddingValues = object : PaddingValues by PaddingValues() {
        override fun calculateBottomPadding(): Dp = with(density) { visiblePx.toDp() }
    }
    // A floating bar samples real scrolling content all the way to the screen edge.
    val viewport: PaddingValues = if (overlay) PaddingValues() else visible
    val dock: PaddingValues = if (overlay) visible else PaddingValues()
    val hidden: PaddingValues = object : PaddingValues by PaddingValues() {
        override fun calculateBottomPadding(): Dp = with(density) { (if (overlay) heightPx else heightPx - visiblePx).toDp() }
    }
}

internal val LocalNavigationBarSpace = staticCompositionLocalOf {
    NavigationBarSpace(0, Density(1f), mutableFloatStateOf(0f))
}
