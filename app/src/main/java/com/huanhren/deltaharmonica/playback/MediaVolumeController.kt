package com.huanhren.deltaharmonica.playback

import android.media.AudioManager
import android.os.Build
import kotlin.math.roundToInt

/**
 * Canonical media-stream volume snapshot shared across in-app Compose sheets and in-game overlays.
 */
data class MediaVolumeState(
    val level: Int,
    val minimum: Int,
    val maximum: Int,
    val fixed: Boolean = false,
) {
    val adjustable: Boolean get() = !fixed && maximum > minimum
    val percent: Int
        get() = if (maximum <= minimum) {
            if (maximum <= 0) 0 else 100
        } else {
            (((level - minimum) * 100) / (maximum - minimum)).coerceIn(0, 100)
        }
    val canLower: Boolean get() = adjustable && level > minimum
    val canRaise: Boolean get() = adjustable && level < maximum
}

internal fun AudioManager.readMediaVolumeState(): MediaVolumeState? = runCatching {
    val stream = AudioManager.STREAM_MUSIC
    val minimum = if (Build.VERSION.SDK_INT >= 28) getStreamMinVolume(stream) else 0
    val maximum = getStreamMaxVolume(stream).coerceAtLeast(minimum)
    val current = getStreamVolume(stream).coerceIn(minimum, maximum)
    MediaVolumeState(level = current, minimum = minimum, maximum = maximum, fixed = isVolumeFixed)
}.getOrNull()

internal fun AudioManager.setMediaVolumeLevel(level: Int): Boolean = try {
    setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
    true
} catch (_: RuntimeException) {
    false
}

internal fun AudioManager.adjustMediaVolumeStep(step: Int): Boolean {
    if (step == 0) return false
    val direction = if (step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
    return try {
        adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        true
    } catch (_: RuntimeException) {
        false
    }
}
