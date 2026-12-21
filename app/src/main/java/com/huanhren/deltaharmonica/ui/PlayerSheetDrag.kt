package com.huanhren.deltaharmonica.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huanhren.deltaharmonica.ui.theme.studioMotionEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

// Navigation owns the remaining travel after a successful swipe. The source stays
// at its release position until the destination takes over.
internal class PlayerSheetHandoff {
    var expandLiftPx = 0f
    var collapseOffsetPx = 0f
    fun clearExpand() { expandLiftPx = 0f }
    fun clearCollapse() { collapseOffsetPx = 0f }
}

internal val LocalPlayerSheetHandoff = staticCompositionLocalOf<PlayerSheetHandoff?> { null }

internal enum class SheetGesture(
    val direction: Int,
    val resistance: Float,
    val limit: Dp,
    val threshold: Dp,
    val minimumFling: Dp,
) {
    Expand(-1, .52f, 24.dp, 18.dp, 5.dp),
    Collapse(1, .58f, 96.dp, 36.dp, 8.dp),
}

internal class PlayerSheetDrag(
    private val gesture: SheetGesture,
    density: Density,
    private val animated: Boolean,
    private val scope: CoroutineScope,
    private val onCommit: (Float) -> Unit,
) {
    private val limit = with(density) { gesture.limit.toPx() }
    private val threshold = with(density) { gesture.threshold.toPx() }
    private val minimumFling = with(density) { gesture.minimumFling.toPx() }
    private val flingSpeed = with(density) { 500.dp.toPx() }
    private var distance by mutableFloatStateOf(0f)
    private var rebound: Job? = null
    val offsetPx: Float get() = if (animated) distance * gesture.direction else 0f
    val previewFraction: Float get() = if (animated) (distance / limit).coerceIn(0f, 1f) else 0f

    fun start() {
        rebound?.cancel()
    }

    fun move(delta: Float) {
        distance = (distance + delta * gesture.direction * gesture.resistance).coerceIn(0f, limit)
    }

    fun release(velocityY: Float) {
        val speed = velocityY * gesture.direction
        if (distance >= threshold || (distance >= minimumFling && speed >= flingSpeed)) {
            onCommit(offsetPx)
        } else {
            settle(speed)
        }
    }

    fun reset() {
        rebound?.cancel()
        distance = 0f
    }

    fun settle(speed: Float = 0f) {
        if (!animated || distance == 0f) {
            reset()
            return
        }
        rebound = scope.launch {
            animate(
                initialValue = distance,
                targetValue = 0f,
                initialVelocity = speed.coerceIn(-flingSpeed, flingSpeed) * gesture.resistance,
                animationSpec = MusicMotion.gestureSettleSpring(),
            ) { value, _ -> distance = value.coerceIn(0f, limit) }
        }
    }
}

@Composable
internal fun rememberPlayerSheetDrag(gesture: SheetGesture, onCommit: (Float) -> Unit): PlayerSheetDrag {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val animated = studioMotionEnabled()
    val commit by rememberUpdatedState(onCommit)
    val drag = remember(gesture, density, animated) {
        PlayerSheetDrag(gesture, density, animated, scope) { commit(it) }
    }
    DisposableEffect(drag) { onDispose { drag.reset() } }
    return drag
}

internal enum class DragAxis { Horizontal, Vertical }

internal fun dragAxis(dx: Float, dy: Float, touchSlop: Float): DragAxis? = when {
    dx * dx + dy * dy <= touchSlop * touchSlop -> null
    abs(dx) > abs(dy) -> DragAxis.Horizontal
    else -> DragAxis.Vertical
}

internal fun Modifier.verticalSheetDrag(drag: PlayerSheetDrag): Modifier = pointerInput(drag) {
    val velocity = VelocityTracker()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        velocity.resetTracking()
        velocity.addPointerInputChange(down)
        val slop = viewConfiguration.touchSlop
        var started = false
        var lastMoveUptime = down.uptimeMillis
        while (true) {
            // Intercept before child click handlers see the up. Never transfer a drag to a second finger.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull()
            if (change == null || change.id != down.id || change.isConsumed) {
                event.changes.forEach { it.consume() }
                if (started) drag.settle()
                break
            }
            velocity.addPointerInputChange(change)
            if (!started) {
                val travel = change.position - down.position
                when (dragAxis(travel.x, travel.y, slop)) {
                    null -> if (change.pressed) continue else break
                    DragAxis.Horizontal -> {
                        change.consume()
                        break
                    }
                    DragAxis.Vertical -> {
                        change.consume()
                        if (!change.pressed) break
                        drag.start()
                        drag.move(travel.y * (1f - slop / travel.getDistance()))
                        lastMoveUptime = change.uptimeMillis
                        started = true
                        continue
                    }
                }
            }
            val delta = change.position.y - change.previousPosition.y
            change.consume()
            if (!change.pressed) {
                val held = change.uptimeMillis - lastMoveUptime > 64L
                drag.release(if (held) 0f else velocity.calculateVelocity().y)
                break
            }
            if (abs(delta) > .25f) lastMoveUptime = change.uptimeMillis
            if (delta != 0f) drag.move(delta)
        }
    }
}
