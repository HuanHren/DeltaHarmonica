package com.huanhren.deltaharmonica.ui

import kotlin.math.abs
import kotlin.math.sign

internal class NavigationScrollGesture(private val threshold: Float) {
    private var travel = 0f
    private var hideDirection = 0f
    private var revealDirection = 0f
    var pointerDown = false
        private set

    fun beginDrag() {
        travel = 0f
        revealDirection = 0f
        pointerDown = true
    }

    fun endDrag() {
        travel = 0f
        revealDirection = 0f
        pointerDown = false
    }

    fun visibleAfterScroll(visible: Boolean, delta: Float): Boolean {
        val direction = delta.sign
        if (direction == 0f) return visible
        if (direction == if (visible) revealDirection else hideDirection) {
            travel = 0f
            return visible
        }
        travel = if (delta * travel < 0f) delta else travel + delta
        if (abs(travel) < threshold) return visible
        travel = 0f
        hideDirection = if (visible) direction else 0f
        revealDirection = if (!visible && pointerDown) direction else 0f
        return !visible
    }

    fun reset() {
        travel = 0f
        hideDirection = 0f
        revealDirection = 0f
    }
}
