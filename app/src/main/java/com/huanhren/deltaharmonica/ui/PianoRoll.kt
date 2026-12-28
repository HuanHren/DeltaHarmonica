package com.huanhren.deltaharmonica.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.playback.*
import com.huanhren.deltaharmonica.ui.theme.StudioTheme
import kotlin.math.*

@Composable
internal fun PianoRoll(s: PreviewState, score: PreviewScore, player: PreviewPlayer, zoom: Float, onZoom: (Float) -> Unit) {
    val colors = StudioTheme.colorScheme
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val ink = colors.onSurface
    var draggingWindow by remember(score) { mutableStateOf<RollWindow?>(null) }
    var dragTime by remember(score) { mutableLongStateOf(0L) }
    val position = if (draggingWindow != null) dragTime else s.position
    val window = draggingWindow ?: RollWindow(score.duration, s.position, zoom)
    val liveWindow by rememberUpdatedState(window)
    val liveZoom by rememberUpdatedState(zoom)
    val label = stringResource(R.string.preview_roll)
    val progress = spokenTimeline(position, score.duration)
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val labels = remember(score) { List(score.rows) { pitch(score.high - it) } }
    val height = (score.rows * 16 + 24).coerceIn(204, 350)
    Canvas(Modifier.fillMaxWidth().height(height.dp).testTag("preview/roll")
        .semantics {
            contentDescription = label
            stateDescription = progress
            previewSeek(player, score, position)
        }
        .pointerInput(score) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val origin = liveWindow
                val gutter = 42.dp.toPx()
                val width = (size.width - gutter).coerceAtLeast(1f)
                var pinchZoom = liveZoom
                var pinching = false
                var paused: PreviewState? = null
                var resume = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed } || player.state.value.score !== score) break
                        if (event.changes.size > 1) {
                            if (!pinching && resume && player.state.value === paused &&
                                lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) {
                                player.toggle()
                            }
                            pinching = true
                            draggingWindow = null
                            pinchZoom = (pinchZoom * event.calculateZoom()).coerceIn(.25f, 8f)
                            onZoom(pinchZoom)
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) break
                            continue
                        }
                        val change = event.changes.singleOrNull() ?: break
                        if (pinching || change.id != down.id) break
                        if (paused == null) {
                            val travel = change.position - down.position
                            when (dragAxis(travel.x, travel.y, viewConfiguration.touchSlop)) {
                                DragAxis.Vertical -> break // leave vertical scrolling to the parent
                                DragAxis.Horizontal -> {
                                    resume = player.state.value.mode == PreviewMode.PLAYING
                                    player.pause()
                                    paused = player.state.value
                                    draggingWindow = origin
                                }
                                null -> if (change.pressed) continue
                            }
                        }
                        // A stop, selection change or song change always supersedes this gesture.
                        if (paused != null && player.state.value !== paused) break
                        change.consume()
                        dragTime = origin.time((change.position.x - gutter) / width)
                        if (change.pressed) continue
                        player.seek(dragTime)
                        if (resume && player.state.value.let {
                                it.mode == PreviewMode.PAUSED && it.position in it.start until it.end
                            }) player.toggle()
                        break
                    }
                } finally {
                    draggingWindow = null
                }
            }
        }) {
        if (size.width <= 42.dp.toPx() || size.height == 0f) return@Canvas
        val axis = 42.dp.toPx()
        val header = 23.dp.toPx()
        val row = (size.height - header) / score.rows
        val width = size.width - axis
        fun x(ms: Long) = axis + width * window.fraction(ms)
        val accent = if (colors.surface.luminance() < .3f) orange else Color(0xFFE46B07)
        val line = ink.copy(.08f)
        paint.textSize = 11.sp.toPx().coerceAtMost(13.dp.toPx())
        paint.color = colors.onSurfaceSecondary.toArgb()
        paint.textAlign = Paint.Align.RIGHT
        val stride = ceil((paint.textSize + 2.dp.toPx()) / row).toInt().coerceAtLeast(1)
        for (i in labels.indices) {
            val top = header + row * i
            val key = score.high - i
            if (labels[i].contains('♯')) drawRect(ink.copy(.054f), Offset(0f, top), Size(size.width, row))
            if (i % stride == 0) drawContext.canvas.nativeCanvas.drawText(labels[i], axis - 7.dp.toPx(),
                top + row / 2 + paint.textSize * .34f, paint)
            drawLine(if (key % 12 == 0) ink.copy(.22f) else line, Offset(axis, top + row), Offset(size.width, top + row))
        }
        drawLine(line, Offset(axis, 0f), Offset(axis, size.height))
        clipRect(left = axis) {
            val step = when {
                window.span > 12000 -> 2000L
                window.span > 4000 -> 1000L
                window.span > 1500 -> 500L
                else -> 100L
            }
            for (t in window.left / step * step..window.left + window.span step step)
                drawLine(line, Offset(x(t), header), Offset(x(t), size.height))
            paint.textAlign = Paint.Align.LEFT
            var nextLabel = axis
            // Original bar positions have no fixed scale after control-induced stretching.
            if (score.simulation == null) for ((ms, bar) in score.meter.visible(window)) {
                val at = x(ms)
                drawLine(ink.copy(.23f), Offset(at, 0f), Offset(at, size.height))
                if (at >= nextLabel && at < size.width - 94.dp.toPx()) {
                    drawContext.canvas.nativeCanvas.drawText("#" + bar, at + 4.dp.toPx(), 15.dp.toPx(), paint)
                    nextLabel = at + 42.dp.toPx()
                }
            }
            paint.textAlign = Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText(
                ((window.left + window.span) / 1000.0).toString() + " s",
                size.width - 6.dp.toPx(), 15.dp.toPx(), paint)
            var index = score.firstVisible(window.left)
            while (index < score.notes.size) {
                val n = score.notes[index++]
                if (n.startTimeMs > window.left + window.span) break
                val end = n.startTimeMs + n.durationMs
                val current = (s.tailFrame < 0 || draggingWindow != null) && position in n.startTimeMs until end
                val fill = when {
                    current && s.mode == PreviewMode.PLAYING -> accent
                    current -> ink.copy(.8f)
                    end <= position -> ink.copy(.22f)
                    else -> accent.copy(.62f)
                }
                val left = max(axis - 12.dp.toPx(), x(n.startTimeMs))
                val top = header + (score.high - n.midiNote + .1f) * row
                val point = Offset(left, top)
                val extent = Size(max(2.dp.toPx(), min(size.width + 12.dp.toPx(), x(end)) - left), row * .8f)
                val corner = CornerRadius(min(row * .26f, 4.dp.toPx()))
                drawRoundRect(fill, point, extent, corner)
                if (n.beforeOctave != null) drawRoundRect(ink, point, extent, corner, style = Stroke(1.3.dp.toPx()))
                if (current && s.mode == PreviewMode.PLAYING) drawRoundRect(Color.White.copy(.8f),
                    point + Offset(0f, extent.height / 2), Size(extent.width, 1.dp.toPx()), corner)
            }
            val a = x(s.start).coerceIn(axis, size.width)
            val b = x(s.end).coerceIn(axis, size.width)
            drawRect(colors.background.copy(.67f), Offset(axis, 0f), Size(a - axis, size.height))
            drawRect(colors.background.copy(.67f), Offset(b, 0f), Size(size.width - b, size.height))
        }
        val pointer = x(position).coerceAtMost(size.width - 1.dp.toPx())
        drawLine(ink, Offset(pointer, 6.dp.toPx()), Offset(pointer, size.height), 1.6.dp.toPx())
        drawCircle(ink, 4.dp.toPx(), Offset(pointer, 6.dp.toPx()))
    }
}
