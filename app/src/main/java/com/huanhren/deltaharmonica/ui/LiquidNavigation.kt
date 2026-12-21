package com.huanhren.deltaharmonica.ui

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.*

internal fun lensScale(x: Float, y: Float, speed: Float) = Offset(
    x / (1f - (.075f * speed).coerceIn(-.2f, .2f)),
    y * (1f - (.025f * speed).coerceIn(-.2f, .2f)),
)

internal fun gravityAngle(x: Float, y: Float, rotation: Int, previous: Float): Float {
    if (x * x + y * y < 1f) return previous
    val degrees = Math.toDegrees(atan2(x, y).toDouble()).toFloat() - 90f * rotation
    return round(degrees / 5f) * 5f
}

@Composable
internal fun Modifier.gravityRim(enabled: Boolean, radius: Dp): Modifier {
    if (!enabled) return this
    val context = LocalContext.current
    val view = LocalView.current
    var degrees by remember { mutableFloatStateOf(0f) }
    LifecycleResumeEffect(view) {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                degrees = gravityAngle(event.values[0], event.values[1], view.display?.rotation ?: 0, degrees)
            }
        }
        if (sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onPauseOrDispose { manager?.unregisterListener(listener) }
    }
    return drawWithContent {
        drawContent()
        if (size.minDimension <= 0f) return@drawWithContent
        val angle = Math.toRadians(degrees.toDouble() - 32.0)
        val vector = Offset(size.width * sin(angle).toFloat(), -size.height * cos(angle).toFloat()) * .5f
        val edge = Brush.linearGradient(
            listOf(Color.White.copy(alpha = .52f), Color.Transparent, Color.White.copy(alpha = .22f)),
            start = center + vector, end = center - vector,
        )
        drawRoundRect(edge, cornerRadius = CornerRadius(radius.toPx()), style = Stroke(1.5.dp.toPx()))
    }
}

internal fun useStudioRail(width: Dp, height: Dp) = width >= 840.dp && height >= 480.dp
