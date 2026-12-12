package com.huanhren.deltaharmonica.overlay

import com.huanhren.deltaharmonica.model.NormalizedPoint
import com.huanhren.deltaharmonica.model.ScreenSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayAnchorStoreTest {
    private class FakeAnchorStorage(initial: Map<String, Float> = emptyMap()) : AnchorStorage {
        val values = initial.toMutableMap()
        override fun contains(key: String): Boolean = key in values
        override fun getFloat(key: String, defaultValue: Float): Float = values[key] ?: defaultValue
        override fun putPair(keyX: String, valueX: Float, keyY: String, valueY: Float) {
            values[keyX] = valueX
            values[keyY] = valueY
        }
    }

    @Test
    fun storesIndependentLandscapeAndPortraitAnchors() {
        val storage = FakeAnchorStorage()
        val store = OverlayAnchorStore(storage)
        val landscape = ScreenSize(2400, 1080)
        val portrait = ScreenSize(1080, 2400)

        assertNull(store.read("player", landscape))
        store.writePlayerAnchor(landscape, NormalizedPoint(0f, .42f))
        store.writeCalibrationAnchor(portrait, NormalizedPoint(1f, .64f))

        assertEquals(NormalizedPoint(0f, .42f), store.read("player", landscape))
        assertNull(store.read("player", portrait))
        assertEquals(NormalizedPoint(1f, .64f), store.readCalibrationAnchor(portrait))
        assertEquals(store.defaultCalibrationAnchor, store.readCalibrationAnchor(landscape))
    }

    @Test
    fun migratesLegacyOrientationSpecificPlayerAnchorsOnce() {
        val storage = FakeAnchorStorage(
            mapOf(
                "x_landscape" to 0f,
                "y_landscape" to .5f,
            ),
        )
        val store = OverlayAnchorStore(storage)
        val landscape = ScreenSize(2400, 1080)

        val migrated = store.readPlayerAnchor(landscape) { size ->
            OverlayFootprint(size, width = 124, height = 48, margin = 8)
        }
        assertEquals(0f, migrated.x, .001f)
        assertEquals(.5f, migrated.y, .05f)
        assertEquals(migrated, store.read("player", landscape))
    }
}
