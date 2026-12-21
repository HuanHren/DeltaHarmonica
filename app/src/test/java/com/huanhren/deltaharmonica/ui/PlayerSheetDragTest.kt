package com.huanhren.deltaharmonica.ui

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSheetDragTest {
    private val commits = mutableListOf<Float>()

    private fun CoroutineScope.drag(gesture: SheetGesture, animated: Boolean = true) =
        PlayerSheetDrag(gesture, Density(2f), animated, this) { commits.add(it) }

    @Test fun materialProgressUsesTheResistedTravelInEachDirection() = runTest {
        val up = drag(SheetGesture.Expand)
        up.move(-46.153847f)
        assertEquals(.5f, up.previewFraction, .001f)
        up.reset()
        assertEquals(0f, up.previewFraction, .001f)
        val down = drag(SheetGesture.Collapse)
        down.move(165.51724f)
        assertEquals(.5f, down.previewFraction, .001f)
        down.move(500f)
        assertEquals(1f, down.previewFraction, .001f)
        val reduced = drag(SheetGesture.Expand, animated = false)
        reduced.move(-800f)
        assertEquals(0f, reduced.previewFraction, .001f)
    }

    @Test fun expansionTracksTheFingerAndClampsToTheMiniPlayerPreview() = runTest {
        val drag = drag(SheetGesture.Expand)
        drag.start()
        drag.move(20f)
        assertEquals(0f, drag.offsetPx, .001f)
        drag.move(-50f)
        assertEquals(-26f, drag.offsetPx, .001f)
        drag.move(-600f)
        assertEquals(-48f, drag.offsetPx, .001f)
        drag.release(0f)
        assertEquals(listOf(-48f), commits)
        drag.reset()
        assertEquals(0f, drag.offsetPx, .001f)
    }

    @Test fun releaseUsesDirectionalVelocityOnlyBeyondTheMinimumDistance() = runTest {
        val expand = drag(SheetGesture.Expand, animated = false)
        expand.move(-12f)
        expand.release(-2000f)
        expand.move(-28f)
        expand.release(2000f)
        expand.move(-28f)
        expand.release(-999f)
        assertTrue(commits.isEmpty())
        expand.move(-28f)
        expand.release(-1000f)
        assertEquals(listOf(0f), commits)
    }

    @Test fun collapseNeedsMoreTravelAndSupportsReducedMotion() = runTest {
        val drag = drag(SheetGesture.Collapse, animated = false)
        drag.move(100f)
        drag.release(0f)
        assertTrue(commits.isEmpty())
        drag.move(130f)
        assertEquals(0f, drag.offsetPx, .001f)
        drag.release(0f)
        assertEquals(listOf(0f), commits)
    }

    @Test fun aSecondDragTakesOverAnInterruptedReboundAtItsVisiblePosition() = runTest {
        val clock = object : MonotonicFrameClock {
            var nanos = 0L
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                nanos += 16_000_000L
                return onFrame(nanos)
            }
        }
        withContext(clock) {
            val drag = drag(SheetGesture.Collapse)
            drag.move(80f)
            drag.release(0f)
            delay(55)
            val rebounding = drag.offsetPx
            assertTrue(rebounding > 0f && rebounding < 46.4f)
            drag.start()
            drag.move(20f)
            delay(300)
            assertEquals(rebounding + 11.6f, drag.offsetPx, .01f)
            drag.settle()
            delay(700)
            assertEquals(0f, drag.offsetPx, .001f)
            assertTrue(commits.isEmpty())
        }
    }
}
