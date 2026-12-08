package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.model.ScreenPoint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class CalibrationPanelFrame(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right get() = left + width
    val bottom get() = top + height
}

/** Finds room for the controls while preserving the displayed markers and their touch area. */
internal fun placeCalibrationPanel(
    bounds: CalibrationPanelFrame,
    preferredWidth: Int,
    minimumWidth: Int,
    minimumHeight: Int,
    maximumHeight: Int,
    targets: List<ScreenPoint>,
    clearance: Int,
    preferredOrigin: ScreenPoint,
): CalibrationPanelFrame? {
    val width = minOf(bounds.width, preferredWidth)
    val height = minOf(bounds.height, maximumHeight)
    if (width < minimumWidth || height < minimumHeight) return null
    val obstacles = targets.map { point ->
        val left = floor(point.x - clearance).toInt()
        val top = floor(point.y - clearance).toInt()
        CalibrationPanelFrame(left, top, ceil(point.x + clearance).toInt() - left, ceil(point.y + clearance).toInt() - top)
    }
    return listOf(width, minimumWidth).distinct().firstNotNullOfOrNull { panelWidth ->
        val lastLeft = bounds.right - panelWidth
        val xCandidates = (listOf(bounds.left, lastLeft, preferredOrigin.x.roundToInt().coerceIn(bounds.left, lastLeft)) +
            obstacles.flatMap { listOf(it.left - panelWidth, it.right) }).distinct()
        xCandidates.asSequence().filter { it in bounds.left..lastLeft }.flatMap { left ->
            val blockers = obstacles.filter { it.left < left + panelWidth && it.right > left }
            val lastTop = bounds.bottom - minimumHeight
            val yCandidates = (listOf(bounds.top, preferredOrigin.y.roundToInt(), bounds.bottom - height) +
                blockers.flatMap { listOf(it.bottom, it.top - height) }).map { it.coerceIn(bounds.top, lastTop) }.distinct()
            yCandidates.asSequence().mapNotNull { top ->
                if (blockers.any { top >= it.top && top < it.bottom }) return@mapNotNull null
                val bottom = blockers.filter { it.top > top }.minOfOrNull { it.top } ?: bounds.bottom
                val panelHeight = minOf(height, bottom - top)
                if (panelHeight < minimumHeight) null else CalibrationPanelFrame(left, top, panelWidth, panelHeight)
            }
        }.minWithOrNull(compareByDescending<CalibrationPanelFrame> { it.height }.thenBy {
            abs(it.left - preferredOrigin.x) + abs(it.top - preferredOrigin.y)
        })
    }
}
