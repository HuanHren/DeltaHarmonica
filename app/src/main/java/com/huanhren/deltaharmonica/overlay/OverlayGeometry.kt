package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.model.*
import kotlin.math.floor
import kotlin.math.roundToInt

object OverlayGeometry {
    fun clampPanelOrigin(origin: ScreenPoint, screen: ScreenSize, width: Int, height: Int): ScreenPoint =
        ScreenPoint(
            origin.x.coerceIn(0f, (screen.width - width).coerceAtLeast(0).toFloat()),
            origin.y.coerceIn(0f, (screen.height - height).coerceAtLeast(0).toFloat()),
        )

    fun snappedPlayerOrigin(origin: ScreenPoint, screen: ScreenSize, width: Int, height: Int, margin: Int): ScreenPoint {
        val available = (screen.width - width).coerceAtLeast(0)
        val inset = margin.coerceAtMost(available / 2)
        return clampPanelOrigin(
            ScreenPoint(if (origin.x <= available / 2f) inset.toFloat() else (available - inset).toFloat(), origin.y),
            screen, width, height,
        )
    }

    // Android accessibility gestures round coordinates when creating touch points.
    fun protectedTouchPoints(targets: List<ScreenPoint>): List<ScreenPoint> = targets.flatMap { point ->
        listOf(point, ScreenPoint(point.x.roundToInt().toFloat(), point.y.roundToInt().toFloat()))
    }.distinct()

    internal fun controlBarOrigin(
        screen: ScreenSize,
        width: Int,
        height: Int,
        targets: List<ScreenPoint>,
        insets: OverlayInsets = OverlayInsets(),
    ): ScreenPoint? {
        if (width > insets.availableWidth(screen) || height > insets.availableHeight(screen)) return null
        val left = insets.left.toFloat()
        val top = insets.top.toFloat()
        val right = (screen.width - insets.right - width).toFloat()
        val bottom = (screen.height - insets.bottom - height).toFloat()
        fun offsets(points: List<Float>, extent: Int, start: Float, end: Float): List<Float> =
            (listOf(start, end) + points.flatMap {
                listOf(floor(it) + 1f, floor(it - extent))
            }).filter { it in start..end }.distinct()

        val xs = offsets(targets.map(ScreenPoint::x), width, left, right).sortedDescending()
        val ys = offsets(targets.map(ScreenPoint::y), height, top, bottom).sorted()
        val candidates = listOf(ScreenPoint(right, top), ScreenPoint(left, top), ScreenPoint(right, bottom), ScreenPoint(left, bottom)) +
            xs.flatMap { x -> listOf(ScreenPoint(x, top), ScreenPoint(x, bottom)) } +
            ys.flatMap { y -> listOf(ScreenPoint(right, y), ScreenPoint(left, y)) }
        return candidates.firstOrNull { origin ->
            targets.none { it.x >= origin.x && it.x < origin.x + width && it.y >= origin.y && it.y < origin.y + height }
        }
    }

    fun windowOrigin(point: NormalizedPoint, size: ScreenSize, markerSize: Int): ScreenPoint {
        val center = Coordinates.toScreen(point, size)
        return ScreenPoint(center.x - markerSize / 2f, center.y - markerSize / 2f)
    }
    fun pointFromOrigin(origin: ScreenPoint, size: ScreenSize, markerSize: Int): NormalizedPoint =
        Coordinates.fromLocal(ScreenPoint(origin.x + markerSize / 2f, origin.y + markerSize / 2f), ScreenPoint(0f, 0f), size)

    fun nudgeTarget(point: NormalizedPoint, size: ScreenSize, dx: Int, dy: Int): NormalizedPoint =
        Coordinates.fromLocal(ScreenPoint(dx.toFloat(), dy.toFloat()), Coordinates.toScreen(point, size), size)

    fun compatible(layout: InstrumentLayout, size: ScreenSize): Boolean {
        if (layout.orientation != size.orientation) return false
        val reference = layout.referenceDisplay ?: return true
        return reference.width == size.width && reference.height == size.height
    }
}

internal data class OverlayInsets(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    fun availableWidth(display: ScreenSize) = (display.width - left - right).coerceAtLeast(1)
    fun availableHeight(display: ScreenSize) = (display.height - top - bottom).coerceAtLeast(1)
}

/** The available travel of a window, after subtracting the entire window and an edge margin. */
internal data class OverlayFootprint(
    val display: ScreenSize,
    val width: Int,
    val height: Int,
    val margin: Int,
    val insets: OverlayInsets = OverlayInsets(),
) {
    private val horizontalSpace = (insets.availableWidth(display) - width).coerceAtLeast(0)
    private val verticalSpace = (insets.availableHeight(display) - height).coerceAtLeast(0)
    private val horizontalMargin = margin.coerceAtMost(horizontalSpace / 2)
    private val verticalMargin = margin.coerceAtMost(verticalSpace / 2)
    private val left = (insets.left + horizontalMargin).toFloat()
    private val top = (insets.top + verticalMargin).toFloat()
    private val right = (insets.left + horizontalSpace - horizontalMargin).toFloat()
    private val bottom = (insets.top + verticalSpace - verticalMargin).toFloat()

    fun clamp(point: ScreenPoint) = ScreenPoint(point.x.coerceIn(left, right), point.y.coerceIn(top, bottom))

    fun originOf(anchor: NormalizedPoint, capsule: OverlayFootprint = this): ScreenPoint =
        clamp(ScreenPoint(left + (right - left) * anchor.x, capsule.top + (capsule.bottom - capsule.top) * anchor.y))

    fun anchorAt(point: ScreenPoint, active: OverlayFootprint = this, previous: NormalizedPoint? = null): NormalizedPoint {
        val midpoint = (active.left + active.right) / 2f
        val side = when {
            point.x < midpoint -> 0f
            point.x > midpoint -> 1f
            else -> previous?.x ?: 1f
        }
        val keepY = previous != null && point.y.roundToInt() == active.originOf(previous, this).y.roundToInt()
        return NormalizedPoint(side, if (keepY) requireNotNull(previous).y else verticalAnchorAt(point.y))
    }

    fun freeAnchorAt(point: ScreenPoint, active: OverlayFootprint, previous: NormalizedPoint): NormalizedPoint {
        val oldOrigin = active.originOf(previous, this)
        return NormalizedPoint(
            if (point.x.roundToInt() == oldOrigin.x.roundToInt()) previous.x
            else ((point.x - active.left) / (active.right - active.left).coerceAtLeast(1f)).coerceIn(0f, 1f),
            if (point.y.roundToInt() == oldOrigin.y.roundToInt()) previous.y
            else verticalAnchorAt(point.y),
        )
    }

    fun anchorAfterPlayerDrag(
        point: ScreenPoint, active: OverlayFootprint, previous: NormalizedPoint, cancelled: Boolean,
    ): NormalizedPoint =
        if (cancelled) freeAnchorAt(point, active, previous) else anchorAt(point, active, previous)

    private fun verticalAnchorAt(y: Float) = ((y - top) / (bottom - top).coerceAtLeast(1f)).coerceIn(0f, 1f)

    fun legacyAnchor(x: Float, y: Float): NormalizedPoint {
        val oldY = (y.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: .24f) * (display.height - height).coerceAtLeast(0)
        return anchorAt(ScreenPoint(0f, oldY)).copy(x = if (x < .5f) 0f else 1f)
    }
}

/** A gesture keeps the raw display coordinates and the starting window dimensions. */
internal class OverlayDrag(
    private val down: ScreenPoint,
    private val origin: ScreenPoint,
    private val touchSlop: Int,
) {
    var lastPosition: ScreenPoint? = null
        private set

    fun position(pointer: ScreenPoint, footprint: OverlayFootprint): ScreenPoint? {
        val dx = pointer.x - down.x
        val dy = pointer.y - down.y
        if (lastPosition == null && dx * dx + dy * dy < touchSlop * touchSlop) return null
        return footprint.clamp(ScreenPoint(origin.x + dx, origin.y + dy)).also { lastPosition = it }
    }
}
