package com.huanhren.deltaharmonica.overlay

import android.content.SharedPreferences
import com.huanhren.deltaharmonica.model.NormalizedPoint
import com.huanhren.deltaharmonica.model.ScreenSize
import java.util.Locale

internal interface AnchorStorage {
    fun contains(key: String): Boolean
    fun getFloat(key: String, defaultValue: Float): Float
    fun putPair(keyX: String, valueX: Float, keyY: String, valueY: Float)
}

internal class SharedPreferencesAnchorStorage(
    private val preferences: SharedPreferences,
) : AnchorStorage {
    override fun contains(key: String): Boolean = preferences.contains(key)
    override fun getFloat(key: String, defaultValue: Float): Float = preferences.getFloat(key, defaultValue)
    override fun putPair(keyX: String, valueX: Float, keyY: String, valueY: Float) {
        preferences.edit().putFloat(keyX, valueX).putFloat(keyY, valueY).apply()
    }
}

/**
 * Persists per-orientation normalized overlay anchors (`anchor_<panel>_<ORIENTATION>_{x,y}`)
 * and transparently migrates legacy `x_portrait` / `y_portrait` / `x_landscape` / `y_landscape` / `x` / `y` keys.
 */
internal class OverlayAnchorStore(
    private val storage: AnchorStorage,
    val defaultPlayerAnchor: NormalizedPoint = NormalizedPoint(1f, .24f),
    val defaultCalibrationAnchor: NormalizedPoint = NormalizedPoint(1f, .16f),
) {
    constructor(preferences: SharedPreferences) : this(SharedPreferencesAnchorStorage(preferences))

    private fun keyFor(panel: String, size: ScreenSize): String = "anchor_${panel}_${size.orientation.name}"

    fun read(panel: String, size: ScreenSize): NormalizedPoint? = readKey(keyFor(panel, size))

    fun write(panel: String, size: ScreenSize, anchor: NormalizedPoint) = writeKey(keyFor(panel, size), anchor)

    fun readCalibrationAnchor(size: ScreenSize): NormalizedPoint =
        read("calibration", size) ?: defaultCalibrationAnchor

    fun writeCalibrationAnchor(size: ScreenSize, anchor: NormalizedPoint) =
        write("calibration", size, anchor)

    fun readPlayerAnchor(size: ScreenSize, capsuleFootprint: (ScreenSize) -> OverlayFootprint): NormalizedPoint {
        val key = keyFor("player", size)
        readKey(key)?.let { return it }
        val legacySuffix = size.orientation.name.lowercase(Locale.ROOT)
        if (!storage.contains("y_$legacySuffix") && !storage.contains("y")) return defaultPlayerAnchor
        val x = storage.getFloat("x_$legacySuffix", storage.getFloat("x", defaultPlayerAnchor.x))
        val y = storage.getFloat("y_$legacySuffix", storage.getFloat("y", defaultPlayerAnchor.y))
        val migrated = capsuleFootprint(size).legacyAnchor(x, y)
        writeKey(key, migrated)
        return migrated
    }

    fun writePlayerAnchor(size: ScreenSize, anchor: NormalizedPoint) =
        write("player", size, anchor)

    private fun readKey(key: String): NormalizedPoint? {
        val x = storage.getFloat("${key}_x", Float.NaN)
        val y = storage.getFloat("${key}_y", Float.NaN)
        return if (x in 0f..1f && y in 0f..1f) NormalizedPoint(x, y) else null
    }

    private fun writeKey(key: String, value: NormalizedPoint) {
        storage.putPair("${key}_x", value.x, "${key}_y", value.y)
    }
}
