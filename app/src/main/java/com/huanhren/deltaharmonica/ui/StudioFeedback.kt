package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.abs
import kotlin.math.sign

internal val LocalStudioFeedback = compositionLocalOf<StudioFeedback?> { null }

internal class StudioFeedback {
    var dockHeightPx by mutableIntStateOf(0)
    class Notice(val text: String)
    var current by mutableStateOf<Notice?>(null)
        private set

    fun show(text: String) {
        current = Notice(text)
    }

    fun dismiss(notice: Notice) {
        if (current === notice) current = null
    }
}

internal fun shouldDismissNotice(offsetPx: Float, density: Density) =
    abs(offsetPx) >= with(density) { 56.dp.toPx() }

@Composable
internal fun StudioSnackbarHost(feedback: StudioFeedback, modifier: Modifier = Modifier) {
    val notice = feedback.current ?: return
    val motion = studioMotionEnabled()
    val density = LocalDensity.current
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 4_000L, containsText = true, containsIcons = true, containsControls = true,
    ) ?: 4_000L
    key(notice, motion, density) {
        val scope = rememberCoroutineScope()
        var settle by remember { mutableStateOf<Job?>(null) }
        var offset by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        LaunchedEffect(dragging, timeout) {
            if (!dragging) {
                delay(timeout)
                feedback.dismiss(notice)
            }
        }

        fun finish(cancelled: Boolean, width: Int) {
            dragging = false
            val dismiss = !cancelled && shouldDismissNotice(offset, density)
            val target = if (dismiss) sign(offset) * width else 0f
            settle = scope.launch {
                if (motion) animate(offset, target, animationSpec = tween(300)) { value, _ -> offset = value }
                else offset = target
                if (dismiss) feedback.dismiss(notice)
            }
        }

        val colors = StudioTheme.colorScheme
        Box(modifier.padding(bottom = with(density) { feedback.dockHeightPx.toDp() }).padding(Spacing.item),
            contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.widthIn(max = 480.dp).fillMaxWidth()
                    .testTag("studio/snackbar")
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        dismiss { feedback.dismiss(notice); true }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { settle?.cancel(); dragging = true },
                            onDragEnd = { finish(false, size.width) },
                            onDragCancel = { finish(true, size.width) },
                        ) { change, dx ->
                            change.consume()
                            offset += dx
                        }
                    }
                    .graphicsLayer {
                        translationX = offset
                        alpha = (1f - abs(offset) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    }
                    .background(colors.onSurface, RoundedCornerShape(18.dp))
                    .padding(start = 16.dp, end = Spacing.fine, top = Spacing.fine, bottom = Spacing.fine),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(notice.text, modifier = Modifier.weight(1f), color = colors.surface,
                    style = StudioTypography.bodyMedium)
                MusicIconButton(ProductIcon.Close, stringResource(R.string.action_close),
                    { feedback.dismiss(notice) }, foreground = colors.surface)
            }
        }
    }
}
