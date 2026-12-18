package com.huanhren.deltaharmonica

import android.content.pm.ActivityInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.huanhren.deltaharmonica.input.DisplaySnapshot
import com.huanhren.deltaharmonica.input.displaySnapshot
import com.huanhren.deltaharmonica.input.BackendAvailability
import com.huanhren.deltaharmonica.model.*
import com.huanhren.deltaharmonica.ui.CalibrationCanvasPanel
import com.huanhren.deltaharmonica.ui.CanvasGeometry
import com.huanhren.deltaharmonica.ui.TargetMarker
import com.huanhren.deltaharmonica.ui.theme.DeltaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** Runs only on a deliberately connected test device. Uses the same UI and DataStore as the app. */
@RunWith(AndroidJUnit4::class)
class StageOneDeviceTest {
    @Before fun launchIsolatedHost() = startIsolatedMainActivity()
    @org.junit.After fun finishIsolatedHost() = closeIsolatedActivities()
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as DeltaHarmonicaApp

    private fun requireEnabledService() {
        assumeTrue("User must enable the accessibility service in Android settings",
            app.accessibilityBackend.status().availability != BackendAvailability.NOT_ENABLED)
        compose.waitUntil(10_000) { app.accessibilityBackend.status().available }
        compose.onNodeWithTag("nav/settings").performClick()
        compose.onNodeWithText("Accessibility", useUnmergedTree = true).performClick()
        compose.onNodeWithText("返回").performClick()
    }

    private fun activateRootBackend() {
        compose.onNodeWithTag("nav/settings").performClick()
        compose.onNodeWithText("Root", useUnmergedTree = true).performClick()
        compose.onNodeWithText("检查 Root 授权").performClick()
        compose.waitUntil(35_000) { app.rootBackend.status().available }
        compose.onNodeWithText("返回").performClick()
    }

    @Test fun rtlCanvasKeepsPhysicalScreenCoordinates() {
        val direction = mutableStateOf(LayoutDirection.Rtl)
        instrumentation.runOnMainSync {
            val activity = resumedIsolatedActivity()
            activity.setContent {
                DeltaTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                        Box(Modifier.fillMaxSize()) {
                            val target = TouchTarget("rtl", "RTL target", NormalizedPoint(0.25f, 0.75f))
                            val geometry = CanvasGeometry(DisplaySnapshot(ScreenSize(1000, 500), 0, true),
                                ScreenPoint(20f, 30f), IntSize(1000, 500))
                            TargetMarker(target, geometry, false)
                            CalibrationCanvasPanel(geometry, listOf(target), "Calibration", false, {}, {},
                                tag = "rtl-calibration") {}
                        }
                    }
                }
            }
        }
        val center = compose.onNodeWithContentDescription("RTL target").fetchSemanticsNode().boundsInRoot.center
        assertEquals(0.25f * 999 - 20, center.x, 1f)
        assertEquals(0.75f * 499 - 30, center.y, 1f)
        val panel = compose.onNodeWithTag("rtl-calibration/panel")
        val rtl = panel.fetchSemanticsNode().boundsInRoot
        instrumentation.runOnMainSync { direction.value = LayoutDirection.Ltr }
        val ltr = panel.fetchSemanticsNode().boundsInRoot
        assertEquals("RTL layout must retain the physical panel x-coordinate", ltr.left, rtl.left, 1f)
        assertEquals("RTL layout must retain the physical panel y-coordinate", ltr.top, rtl.top, 1f)
        assertFalse("The calibration panel must keep the marker clear", rtl.contains(center))
    }

    private fun prepareLandscapeLayout() {
        instrumentation.runOnMainSync { resumedIsolatedActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(10_000) {
            var landscape = false
            instrumentation.runOnMainSync {
                landscape = runCatching {
                    val activity = resumedIsolatedActivity()
                    val display = displaySnapshot(activity)
                    activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                        display.supported && display.size.orientation == LayoutOrientation.LANDSCAPE
                }.getOrDefault(false)
            }
            landscape
        }
        compose.waitForTag("nav/settings", displayed = true).performClick()
        compose.waitForTag("studio/settings/category/calibration").performScrollTo().performClick()
        openCalibrationEditor()
        compose.waitForTag("calibration/expand", displayed = true).performClick()
        val adapt = compose.onAllNodesWithText(app.getString(R.string.calibration_rearrange))
        if (adapt.fetchSemanticsNodes().isNotEmpty()) {
            adapt.onFirst().performClick()
            compose.onNodeWithText(app.getString(R.string.calibration_restore_draft)).performClick()
        }

    }

    private fun openCalibrationEditor() {
        compose.waitForTag("studio/settings/page/calibration", displayed = true)
        compose.onNodeWithText(app.getString(R.string.calibrate)).performScrollTo().performClick()
    }

    @Test fun dragSaveRecreateAndReload() {
        prepareLandscapeLayout()
        compose.onNodeWithTag("calibration/collapse").performClick()
        // Last key is away from the control panel and has enough room for an inward drag.
        val keyLabel = app.getString(R.string.overlay_key, 8)
        val before = compose.onNodeWithContentDescription(keyLabel).fetchSemanticsNode().boundsInRoot.center
        val draftBefore = app.model.state.value.draft
        compose.onNodeWithContentDescription(keyLabel).performTouchInput {
            down(center)
            moveBy(Offset(-70f, -60f))
            moveBy(Offset(-20f, -20f))
            cancel()
        }
        compose.runOnIdle { assertEquals(draftBefore, app.model.state.value.draft) }
        compose.onNodeWithContentDescription(keyLabel).performTouchInput {
            swipe(center, center + Offset(-80f, -70f), durationMillis = 450)
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(keyLabel).fetchSemanticsNodes().isNotEmpty() }
        val after = compose.onNodeWithContentDescription(keyLabel).fetchSemanticsNode().boundsInRoot.center
        assertTrue("Drag must visibly move the target", after.x < before.x - 30f && after.y < before.y - 30f)
        compose.onNodeWithTag("calibration/expand").performClick()
        compose.onNodeWithTag("calibration/save").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(app.getString(R.string.calibration_saved)).fetchSemanticsNodes().isNotEmpty() }
        val saved = runBlocking { app.layouts.load() }!!
        assertEquals(LayoutOrientation.LANDSCAPE, saved.orientation)
        assertEquals((1..8).map { "NOTE_$it" }, saved.targets.filter { it.type == TargetType.NOTE }.map { it.id })
        assertEquals(DefaultLayouts.controls().map { it.id }, saved.targets.filter { it.type != TargetType.NOTE }.map { it.id })
        compose.recreateStudioActivity()
        // Navigation restores the calibration route across recreation.
        compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        openCalibrationEditor()
        compose.waitForTag("calibration/expand", displayed = true)
        val restored = compose.onNodeWithContentDescription(keyLabel).fetchSemanticsNode().boundsInRoot.center
        assertEquals(after.x, restored.x, 2f)
        assertEquals(after.y, restored.y, 2f)
        assertEquals(saved, runBlocking { app.layouts.load() })
    }

    @Ignore("The isolated host does not register an accessibility gesture service")
    @Test fun enabledAccessibilityGestureActuallyHitsSavedTarget() {
        requireEnabledService()
        prepareLandscapeLayout()
        compose.onNodeWithTag("calibration/save").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_title)).performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_start)).performScrollTo().performClick()
        compose.waitUntil(10_000) {
            val result = app.getString(R.string.touch_test_detected, app.getString(R.string.overlay_key, 1))
            compose.onAllNodesWithText(result).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("系统手势完成 · 请核对下方实际命中").assertExists()
    }

    @Ignore("The isolated host prohibits Root commands")
    @Test fun rootGestureActuallyHitsSavedTarget() {
        activateRootBackend()
        prepareLandscapeLayout()
        compose.onNodeWithTag("calibration/save").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_title)).performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_start)).performScrollTo().performClick()
        compose.waitUntil(10_000) {
            val result = app.getString(R.string.touch_test_detected, app.getString(R.string.overlay_key, 1))
            compose.onAllNodesWithText(result).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Root 点击命令完成 · 请核对下方实际命中").assertExists()
    }

    @Ignore("The isolated host prohibits Root commands")
    @Test fun leavingRootTestPageCancelsPendingTap() {
        activateRootBackend()
        prepareLandscapeLayout()
        compose.onNodeWithTag("calibration/save").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        compose.onNodeWithText("测试已保存布局").performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_start)).performScrollTo().performClick()
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("测试已保存布局").performClick()
        compose.onNodeWithText("测试已取消").assertExists()
    }

    @Ignore("The isolated host does not register an accessibility gesture service")
    @Test fun leavingTestPageCancelsPendingTap() {
        requireEnabledService()
        prepareLandscapeLayout()
        compose.onNodeWithTag("calibration/save").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        compose.onNodeWithText("测试已保存布局").performClick()
        compose.onNodeWithText(app.getString(R.string.touch_test_start)).performScrollTo().performClick()
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("测试已保存布局").performClick()
        compose.onNodeWithText("测试已取消").assertExists()
    }
}
