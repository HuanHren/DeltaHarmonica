package com.huanhren.deltaharmonica.overlay

import android.graphics.Path
import android.graphics.Region
import android.os.Build
import android.view.View

internal fun View.trackRoundedGameTouchRegion(cornerRadius: () -> Int) {
    if (Build.VERSION.SDK_INT < 33) return
    var lastWidth = 0
    var lastHeight = 0
    var lastRadius = 0f
    fun applyRegion() {
        if (rootView !== this) return
        val surface = rootSurfaceControl ?: return
        if (width <= 0 || height <= 0) return
        val radius = minOf(cornerRadius().toFloat(), width / 2f, height / 2f)
        if (width == lastWidth && height == lastHeight && radius == lastRadius) return
        lastWidth = width
        lastHeight = height
        lastRadius = radius
        val outline = Path().apply {
            addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
        }
        surface.setTouchableRegion(Region().apply { setPath(outline, Region(0, 0, width, height)) })
    }
    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyRegion() }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) { view.post { applyRegion() } }
        override fun onViewDetachedFromWindow(view: View) { lastWidth = 0 }
    })
}
