package com.huanhren.deltaharmonica

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.data.SongSourceType
import com.huanhren.deltaharmonica.midi.ConversionReport
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.PerformanceScript
import com.huanhren.deltaharmonica.midi.ScriptCodec
import com.huanhren.deltaharmonica.midi.ScriptEvent
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.playback.PlaybackInput
import com.huanhren.deltaharmonica.playback.PlaybackProgress
import com.huanhren.deltaharmonica.playback.PlaybackPreparation
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import com.huanhren.deltaharmonica.ui.AppNavigation
import com.huanhren.deltaharmonica.ui.AppViewModel
import com.huanhren.deltaharmonica.ui.MidiWorkspace
import com.huanhren.deltaharmonica.ui.MiniPlayer
import com.huanhren.deltaharmonica.ui.PlayerProgress
import com.huanhren.deltaharmonica.ui.NavigationStyle
import com.huanhren.deltaharmonica.ui.StudioAppearance
import com.huanhren.deltaharmonica.ui.theme.DeltaTheme
import com.huanhren.deltaharmonica.ui.theme.PrimaryButton
import com.huanhren.deltaharmonica.ui.theme.StudioSwitchPreference
import com.huanhren.deltaharmonica.ui.theme.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductUiDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as DeltaHarmonicaApp
    private lateinit var originalAppearance: StudioAppearance
    private val fixtureHistory = mutableListOf<String>()

    @Before fun checkHost() {
        requireIsolatedTestHost()
        instrumentation.runOnMainSync {
            originalAppearance = app.preferences.appearance.value
            app.preferences.updateAppearance { StudioAppearance(theme = ThemeMode.LIGHT) }
        }
    }
    @After fun close() {
        if (!::originalAppearance.isInitialized) return
        closeIsolatedActivities()
        instrumentation.runOnMainSync {
            fixtureHistory.forEach(app.preferences::removeHistory)
            app.preferences.updateAppearance { originalAppearance }
        }
    }

    @Test fun hapticFeedbackFollowsPreferenceWithoutDuplicatePulses() {
        startIsolatedMainActivity()
        val pulses = mutableListOf<HapticFeedbackType>()
        val recorder = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                pulses += hapticFeedbackType
            }
        }
        var clicks = 0
        instrumentation.runOnMainSync {
            resumedIsolatedActivity().setContent {
                val appearance by app.preferences.appearance.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    DeltaTheme(appearance) {
                        Column {
                            PrimaryButton("Tap", { clicks++ })
                            StudioSwitchPreference(appearance.blur,
                                { app.preferences.updateAppearance { copy(blur = it) } }, "Change")
                        }
                    }
                }
            }
        }
        fun pressBoth() {
            compose.onNodeWithText("Tap").performClick()
            compose.onNode(isToggleable()).performClick()
            compose.waitForIdle()
        }
        pressBoth()
        assertEquals(2, pulses.size)
        compose.runOnIdle { app.preferences.updateAppearance { copy(haptics = false) } }
        pressBoth()
        assertEquals(2, pulses.size)
        compose.runOnIdle { app.preferences.updateAppearance { copy(haptics = true) } }
        pressBoth()
        assertEquals(4, pulses.size)
        assertEquals(3, clicks)
    }

    @Test fun tabFeedbackOnlyOnActualSelectionChanges() {
        startIsolatedMainActivity()
        var pulses = 0
        val recorder = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                pulses++
            }
        }
        instrumentation.runOnMainSync {
            val activity = resumedIsolatedActivity()
            activity.setContent {
                val appearance by app.preferences.appearance.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    DeltaTheme(appearance) { AppNavigation(app.model, activity) }
                }
            }
        }
        compose.waitForTag("nav/settings").performClick().assertIsSelected()
        compose.waitForTag("nav/settings").performClick()
        compose.runOnIdle {
            assertEquals(1, pulses)
            app.preferences.updateAppearance { copy(haptics = false) }
        }
        compose.waitForTag("nav/home").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(1, pulses) }
    }

    @Test fun navigationAndThemeSurviveRecreation() {
        startIsolatedMainActivity()
        compose.onNodeWithTag("nav/settings").performClick()
        compose.waitForTag("studio/settings/category/appearance").performScrollTo().performClick()
        compose.chooseStudioOption("studio/theme", app.getString(R.string.standard_dark))
        assertFalse(app.rootUiAllowed)
        compose.recreateStudioActivity()
        compose.waitForTag("studio/settings/page/appearance", displayed = true)
        compose.onNodeWithTag("studio/theme").assert(hasText(app.getString(R.string.standard_dark)))
        compose.chooseStudioOption("studio/theme", app.getString(R.string.standard_light))
        compose.onNodeWithTag("studio/theme").assert(hasText(app.getString(R.string.standard_light)))
        compose.chooseStudioOption("studio/theme", app.getString(R.string.standard_system))
        compose.onNodeWithTag("studio/theme").assert(hasText(app.getString(R.string.standard_system)))
        compose.onNodeWithTag("studio/settings/back").performClick()
        compose.waitForTag("studio/settings-scroll", displayed = true)
        compose.waitForTag("nav/player").performClick()
        compose.onNodeWithTag("nav/player").assertIsSelected()
    }

    @Test fun libraryScrollsAndFiltersManySongs() = exerciseLibrary(false)

    @Test fun floatingLensAndTouchMenus() = exerciseLibrary(true)

    private fun exerciseLibrary(floating: Boolean) {
        if (floating) instrumentation.runOnMainSync {
            app.preferences.updateAppearance { StudioAppearance(theme = ThemeMode.LIGHT, navigationStyle = NavigationStyle.FLOATING) }
        }
        startIsolatedMainActivity()
        val isolated = app as IsolatedTestApplication
        val fixture = if (floating) "product-glass-library" else "product-library"
        val songs = SongLibraryRepository(isolated.newTestDirectory(fixture))
        val store = ViewModelStore()
        lateinit var model: AppViewModel
        try {
            instrumentation.runOnMainSync {
                val activity = resumedIsolatedActivity()
                val factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        AppViewModel(app.layouts, app.rootBackend, app.accessibilityBackend, app.backends,
                            songs, app.contentResolver, preferences = app.preferences, rootUiAllowed = false,
                            onlineLibrary = app.onlineLibrary) as T
                }
                model = ViewModelProvider(store, factory)[AppViewModel::class.java]
                activity.setContent {
                    val appearance by app.preferences.appearance.collectAsStateWithLifecycle()
                    DeltaTheme(appearance) { AppNavigation(model, activity) }
                }
            }
            compose.onNodeWithTag("nav/home").assertIsDisplayed()
            compose.onNodeWithTag("studio/menu").assertDoesNotExist()
            compose.waitUntil(5000) { !model.libraryLoading.value }
            if (floating) {
                compose.onNodeWithTag("nav/library").performClick()
                compose.waitForTag("library/list", displayed = true)
                populateAndCheckLibrary(songs, captureGlass = true)
                return
            }
            captureStudioFrame(compose, "home-first-use")
            compose.onNodeWithTag("nav/library").performClick()
            val emptyLibrary = app.getString(R.string.library_empty)
            compose.waitUntil(5_000) { compose.onAllNodesWithText(emptyLibrary).fetchSemanticsNodes().isNotEmpty() }
            captureStudioFrame(compose, "library-empty-light")
            compose.onNodeWithTag("nav/player").performClick()
            compose.waitForTag("player/collapse", displayed = true)
            compose.onNodeWithText(app.getString(R.string.player_pick)).assertIsDisplayed()
            compose.onNodeWithTag("player/open-library").assertIsDisplayed()
            compose.onNodeWithTag("player/import").assertIsDisplayed()
            compose.onNodeWithTag("player/online").assertIsDisplayed()
            captureStudioFrame(compose, "player-batch-no-song")
            compose.onNodeWithTag("player/collapse").performClick()
            compose.waitForTag("home/play", displayed = true)
            compose.onNodeWithTag("nav/home").assertIsSelected()
            compose.onNodeWithTag("nav/library").performClick()
            compose.waitForTag("library/list", displayed = true)
            val activeSongId = populateAndCheckLibrary(songs)
            verifyLandscapePlayer(model)
            verifyTrackManagement(songs, activeSongId)
        } finally {
            instrumentation.runOnMainSync { store.clear() }
        }
    }

    private fun populateAndCheckLibrary(songs: SongLibraryRepository, captureGlass: Boolean = false): String {
        fun script(index: Int) = PerformanceScript(1, "profile", "fingerprint", "fixture-$index", 0,
            MonophonyPolicy.HIGHEST_NOTE, false, List(32) { event ->
                ScriptEvent(event * 630L, 260, 60, "NOTE_1", Region.NATURAL, false)
            })
        val titles = listOf("雨后的站台", "晚风沿着海岸", "窗边晨光", "九月来信", "未眠的海", "玻璃花房")
        val items = runBlocking {
            List(55) { index ->
                val score = script(index)
                val title = titles.getOrNull(54 - index) ?: "UI-fixture-${index.toString().padStart(2, '0')}"
                songs.add(title, SongSourceType.JSON, ScriptCodec.encode(score).toByteArray(), score, emptyList())
            }
        }
        instrumentation.runOnMainSync {
            items.takeLast(4).forEachIndexed { index, item ->
                app.preferences.recordSession(item.id, now = 1794997800000L + index)
                fixtureHistory += item.id
            }
        }
        compose.onNodeWithTag("library/list").performScrollToIndex(0)
        if (captureGlass) {
            val capsule = compose.waitForTag("studio/capsule", displayed = true)
            val label = compose.onNodeWithTag("nav/library")
            val x = label.fetchSemanticsNode().boundsInRoot.center.x - capsule.fetchSemanticsNode().boundsInRoot.left
            captureStudioFrame(compose, "glass-rest")
            capsule.performTouchInput { down(Offset(x, centerY)) }
            captureStudioFrame(compose, "glass-pressed")
            capsule.performTouchInput { moveTo(Offset(centerX, centerY), delayMillis = 120) }
            captureStudioFrame(compose, "glass-drag")
            capsule.performTouchInput { cancel() }
            label.assertIsSelected()
            assertEquals(label.fetchSemanticsNode().boundsInRoot.center.x,
                compose.onNodeWithTag("studio/indicator").fetchSemanticsNode().boundsInRoot.center.x, 2f)
            val entry = compose.onNodeWithTag("library/actions/${items.last().id}")
            entry.performClick()
            val menu = compose.waitForTag("library/track-popup", displayed = true)
            val bounds = compose.onNodeWithTag("library/action-open", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width < compose.onRoot().fetchSemanticsNode().boundsInRoot.width * .85f)
            assertTrue(bounds.center.x < entry.fetchSemanticsNode().boundsInRoot.center.x)
            captureStudioFrame(compose, "glass-menu")
            instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            menu.assertDoesNotExist()
            compose.onNode(hasText("窗边晨光") and hasClickAction() and
                hasAnySibling(hasTestTag("library/actions/${items[52].id}")))
                .performTouchInput { longClick(Offset(width * .15f, centerY)) }
            compose.waitForTag("library/track-popup", displayed = true)
            val leftMenu = compose.onNodeWithTag("library/action-open", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(leftMenu.center.x < bounds.center.x)
            captureStudioFrame(compose, "glass-long-press")
            return items.last().id
        }
        compose.onNodeWithText(app.getString(R.string.library_sort_recent)).assertIsDisplayed()
        captureStudioFrame(compose, "library-recent-light")
        compose.onNodeWithTag("library/filters").assert(hasText(app.getString(R.string.library_filters))).performClick()
        compose.waitForTag("library/favorites-only", displayed = true)
        compose.onNodeWithText(app.getString(R.string.library_filter_source)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.library_filter_order)).assertIsDisplayed()
        captureStudioFrame(compose, "library-batch-filters")
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.waitForTag("library/list", displayed = true)
        compose.onNodeWithTag("library/list").performScrollToNode(hasText("UI-fixture-07"))
        compose.onNodeWithText("UI-fixture-07").assertIsDisplayed()
        compose.onNodeWithTag("library/list").performScrollToIndex(3)
        captureStudioFrame(compose, "library-list-light")
        compose.onNodeWithTag("library/open-search").performClick()
        compose.onNodeWithTag("library/search").performTextInput("雨后")
        compose.onNodeWithText("雨后的站台").assertExists()
        compose.onNodeWithText("UI-fixture-18").assertDoesNotExist()
        captureStudioFrame(compose, "library-search-light", includeSystemUi = true)
        compose.onNode(hasText("雨后的站台") and hasAnyAncestor(hasTestTag("library/list")) and hasClickAction())
            .performTouchInput { longClick() }
        compose.onNodeWithTag("library/action-open", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("player/start").assertDoesNotExist()
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag("library/actions/${items.last().id}").performClick()
        compose.onNodeWithText(app.getString(R.string.library_rename)).assertExists()
        captureStudioFrame(compose, "library-track-actions")
        compose.onNodeWithTag("library/action-open", useUnmergedTree = true).performClick()
        compose.waitForTag("player/current-note")
        compose.onNodeWithTag("nav/player").assertIsSelected()
        captureStudioFrame(compose, "player-light")
        compose.onNodeWithTag("player/start").assert(hasText(app.getString(R.string.studio_play))).assertIsNotEnabled()
        compose.onNodeWithTag("player/stop").assert(hasText(app.getString(R.string.overlay_stop))).assertIsNotEnabled()
        compose.onNodeWithTag("player/details").assertDoesNotExist()

        compose.onNodeWithTag("player/collapse").performClick()
        compose.waitForTag("mini/open", displayed = true).assertExists()
        captureStudioFrame(compose, "library-mini-player")
        // Open the already active song directly from its library row, as opposed to the dock.
        compose.mainClock.autoAdvance = false
        try {
            compose.onNode(hasText("雨后的站台") and hasAnyAncestor(hasTestTag("library/list")) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            compose.mainClock.advanceTimeBy(64)
            captureStudioFrame(compose, "library-player-early")
            compose.mainClock.advanceTimeBy(80)
            captureStudioFrame(compose, "library-player-entering")
            val handle = compose.onNodeWithTag("player/drag-handle").fetchSemanticsNode()
            val bar = compose.onNodeWithTag("studio/capsule").fetchSemanticsNode()
            assertTrue("Row tap triggered full-screen sheet travel", handle.boundsInRoot.top < bar.boundsInRoot.top / 4)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForTag("player/current-note")
        checkLastRowAboveNavigation(compose, "player/scroll", "player/volume", "player-bottom")
        compose.onNodeWithTag("player/collapse").performClick()
        compose.waitForTag("mini/open", displayed = true)
        val beforeExpand = PlaybackPreparation.progress.value
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("mini/open").performSemanticsAction(SemanticsActions.OnClick)
            compose.mainClock.advanceTimeBy(96)
            captureStudioFrame(compose, "mini-player-early")
            compose.mainClock.advanceTimeBy(48)
            captureStudioFrame(compose, "mini-player-expanding")
            compose.onNodeWithTag("player/collapse").performSemanticsAction(SemanticsActions.OnClick)
            compose.mainClock.advanceTimeBy(480)
            compose.onNodeWithTag("mini/open").assertIsDisplayed()
            compose.onNodeWithTag("player/collapse").assertDoesNotExist()
            assertEquals(beforeExpand, PlaybackPreparation.progress.value)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val mini = compose.onNodeWithTag("mini/open")
        val restingY = mini.fetchSemanticsNode().boundsInRoot.top
        mini.performTouchInput {
            down(center)
            moveBy(Offset(width * .40f, -height * .25f))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("player/collapse").assertDoesNotExist()
        mini.performTouchInput {
            down(0, center)
            down(1, center + Offset(20f, 0f))
            up(0)
            moveBy(1, Offset(0f, -height * 1.5f))
            up(1)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("player/collapse").assertDoesNotExist()
        mini.performTouchInput {
            down(center)
            moveBy(Offset(0f, -height.toFloat()), delayMillis = 60)
            cancel()
        }
        compose.waitForIdle()
        assertEquals(restingY, mini.fetchSemanticsNode().boundsInRoot.top, 2f)
        compose.onNodeWithTag("player/collapse").assertDoesNotExist()
        mini.performTouchInput { swipe(center, center - Offset(0f, height * 1.5f), durationMillis = 240) }
        compose.waitForTag("player/drag-handle", displayed = true).performTouchInput {
            swipe(center, center + Offset(0f, height * 2f), durationMillis = 260)
        }
        compose.waitForTag("mini/open", displayed = true)
        assertEquals(restingY, mini.fetchSemanticsNode().boundsInRoot.top, 2f)
        assertEquals(beforeExpand, PlaybackPreparation.progress.value)
        compose.mainClock.autoAdvance = false
        try {
            mini.performSemanticsAction(SemanticsActions.OnClick)
            compose.mainClock.advanceTimeBy(192)
            captureStudioFrame(compose, "mini-player-late")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForTag("player/current-note")
        instrumentation.runOnMainSync { app.preferences.setTheme(ThemeMode.DARK) }
        captureStudioFrame(compose, "player-dark")
        compose.onNodeWithTag("nav/settings").performClick()
        compose.waitForTag("studio/settings-scroll", displayed = true)
        compose.onNodeWithTag("mini/open").assertDoesNotExist()
        captureStudioFrame(compose, "settings-without-mini-player")
        compose.onNodeWithTag("studio/settings/category/advanced").performScrollTo().performClick()
        compose.waitForTag("studio/settings/page/advanced", displayed = true)
        compose.onNodeWithText(app.getString(R.string.player_script_timing)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.player_export)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("studio/settings/back").performClick()
        compose.waitForTag("studio/settings-scroll", displayed = true)
        // Selecting Library after saving [Library, Player] must normalize transient Player off the restored Library stack.
        compose.onNodeWithTag("nav/library").performClick().assertIsSelected()
        compose.waitForTag("library/list", displayed = true)
        compose.onNodeWithTag("player/collapse").assertDoesNotExist()
        compose.onNodeWithTag("nav/settings").performClick().assertIsSelected()
        compose.waitForTag("studio/settings-scroll", displayed = true)
        return items.last().id
    }

    private fun verifyLandscapePlayer(model: AppViewModel) {
        instrumentation.runOnMainSync { resumedIsolatedActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(10_000) {
            var landscape = false
            instrumentation.runOnMainSync {
                landscape = runCatching {
                    resumedIsolatedActivity().resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                }.getOrDefault(false)
            }
            landscape
        }
        instrumentation.runOnMainSync {
            val activity = resumedIsolatedActivity()
            activity.setContent {
                val appearance by app.preferences.appearance.collectAsStateWithLifecycle()
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * 1.30f)) {
                    DeltaTheme(appearance) { AppNavigation(model, activity) }
                }
            }
        }
        compose.waitForTag("nav/player", displayed = true).performClick()
        compose.waitForTag("player/start", displayed = true).assertExists()
        compose.onNodeWithText("雨后的站台").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.player_preview_session)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.player_range_16)).assertIsDisplayed()
        captureStudioFrame(compose, "player-large-font-landscape")
        compose.onNodeWithTag("player/skip-semitone").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("player/volume").performScrollTo().assertIsDisplayed()
        captureStudioFrame(compose, "player-landscape-quick-controls")
        compose.waitForTag("player/collapse", displayed = true).performClick()
        compose.waitForTag("nav/home", displayed = true).assertIsSelected()
        compose.onNodeWithTag("nav/library").performClick()
        compose.waitForTag("library/list", displayed = true)
    }

    private fun verifyTrackManagement(songs: SongLibraryRepository, id: String) {
        val actions = "library/actions/$id"
        compose.onNodeWithTag("library/list").performScrollToNode(hasTestTag(actions))
        compose.waitForTag(actions, displayed = true).performClick()
        compose.onNodeWithText(app.getString(R.string.game_music_favorite)).performClick()
        compose.waitUntil(5000) { songs.items.value.any { it.id == id && it.favorite } }
        compose.waitForTag(actions, displayed = true).performClick()
        compose.onNodeWithText(app.getString(R.string.game_music_unfavorite)).assertExists()
        val rename = compose.onNodeWithText(app.getString(R.string.library_rename))
        compose.waitUntil(5_000) { SemanticsProperties.Disabled !in rename.fetchSemanticsNode().config }
        captureStudioFrame(compose, "glass-before-rename")
        rename.assertIsEnabled().performClick()
        captureStudioFrame(compose, "glass-after-rename")
        compose.waitForTag("library/rename-input", displayed = true).performTextReplacement("雨后的站台（改名）")
        compose.onNodeWithText(app.getString(R.string.action_save)).performClick()
        compose.waitUntil(5000) { songs.items.value.any { it.id == id && it.displayName == "雨后的站台（改名）" } }
        assertEquals(true, songs.items.value.find { it.id == id }?.favorite)
        // Verify Library filter state survives both Library -> Settings -> Library and Library -> Home -> Library.
        compose.onNodeWithTag("library/list").performScrollToNode(hasTestTag("library/filters"))
        compose.waitForTag("library/filters", displayed = true).performClick()
        compose.waitForTag("library/favorites-only", displayed = true).performClick()
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        val oneFavoriteCount = app.resources.getQuantityString(R.plurals.library_track_count, 1, 1)
        compose.onNodeWithText(oneFavoriteCount).assertIsDisplayed()
        compose.onNodeWithTag("nav/settings").performClick().assertIsSelected()
        compose.onNodeWithTag("nav/library").performClick().assertIsSelected()
        compose.onNodeWithText(oneFavoriteCount).assertIsDisplayed()
        compose.onNodeWithTag("nav/home").performClick().assertIsSelected()
        compose.onNodeWithTag("nav/library").performClick().assertIsSelected()
        compose.onNodeWithText(oneFavoriteCount).assertIsDisplayed()
        compose.waitForTag("library/filters", displayed = true).performClick()
        compose.waitForTag("library/favorites-only", displayed = true).performClick()
        instrumentation.runOnMainSync { resumedIsolatedActivity().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithTag("library/list").performScrollToNode(hasTestTag(actions))
        compose.waitForTag(actions, displayed = true).performClick()
        compose.onNodeWithText(app.getString(R.string.library_delete_track)).performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText(app.getString(R.string.library_delete)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(app.getString(R.string.library_delete)).assertIsDisplayed().assertIsEnabled()
        compose.waitForIdle()
        assertEquals(55, songs.items.value.size)
        // Dismissing the delete dialog clears semantics and blocks confirmation during the exit transition.
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText(app.getString(android.R.string.cancel)).performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(app.getString(R.string.library_delete)).assertCountEquals(0)
            assertEquals(55, songs.items.value.size)
            compose.mainClock.advanceTimeBy(600)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertEquals(55, songs.items.value.size)
        compose.waitForTag(actions, displayed = true).performClick()
        compose.onNodeWithText(app.getString(R.string.library_delete_track)).performClick()
        compose.onNodeWithText(app.getString(R.string.library_delete)).performClick()
        compose.waitUntil(5000) { songs.items.value.size == 54 }
        compose.onNodeWithTag("mini/player").assertDoesNotExist()
    }

    @Test fun playbackCurrentNoteCompletionAndFailureAreReadable() {
        startIsolatedMainActivity()
        instrumentation.runOnMainSync {
            resumedIsolatedActivity().setContent {
                DeltaTheme(ThemeMode.DARK) {
                    Column {
                        PlayerProgress(PlaybackProgress(8, 2, "NOTE_3", "正在演奏", PlaybackStatus.PLAYING), 8)
                        PlayerProgress(PlaybackProgress(8, 2, null, "已暂停", PlaybackStatus.PAUSED, elapsedMs = 3000, durationMs = 8000), 8)
                        PlayerProgress(PlaybackProgress(8, 8, null, "演奏已完成", PlaybackStatus.COMPLETED), 8)
                        PlayerProgress(PlaybackProgress(8, 2, null, "演奏异常", PlaybackStatus.FAILED), 8)
                    }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.music_numbered_key, 3)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.player_phase_completed)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.player_phase_failed)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.session_paused)).assertIsDisplayed()
        compose.onNodeWithText("0:03").assertIsDisplayed()
        compose.onAllNodesWithTag("player/progress").assertCountEquals(4)
    }

    @Test fun miniAndFullPlayersReflectTheSamePlaybackProgress() {
        startIsolatedMainActivity()
        val previousProgress = PlaybackPreparation.progress.value
        val previousInput = PlaybackPreparation.activeInput
        val track = PerformanceScript(
            1, "profile", "fingerprint", "session-fixture", 0, MonophonyPolicy.HIGHEST_NOTE, false,
            List(8) { index -> ScriptEvent(index * 1_000L, 250, 60, "NOTE_1", Region.NATURAL, false) },
        )
        val workspace = MidiWorkspace().apply {
            songId = "session-fixture"
            name = "演奏进度"
            report = ConversionReport(track, emptyList(), 0)
        }
        try {
            instrumentation.runOnMainSync {
                PlaybackPreparation.activeInput = PlaybackInput.ACCESSIBILITY
                PlaybackPreparation.progress.value = PlaybackProgress(
                    total = 8, completed = 2, elapsedMs = 3_000, durationMs = 8_000, phase = PlaybackStatus.PAUSING,
                )
                resumedIsolatedActivity().setContent {
                    DeltaTheme(ThemeMode.LIGHT) {
                        Column {
                            val progress by PlaybackPreparation.progress.collectAsStateWithLifecycle()
                            PlayerProgress(progress, planned = 8, plannedMs = 8_000L)
                            MiniPlayer(workspace, onOpen = {}, allowStart = false)
                        }
                    }
                }
            }
            val initial = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(.375f, 0f..1f))
            compose.onNodeWithTag("player/progress").assert(initial)
            compose.onNodeWithTag("mini/progress").assert(initial)
            val spoken = SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                app.getString(
                    R.string.player_spoken_progress,
                    app.getString(R.string.music_duration, 0L, 3L),
                    app.getString(R.string.music_duration, 0L, 8L),
                ),
            )
            compose.onNodeWithTag("player/progress").assert(spoken)
            compose.onNodeWithTag("mini/progress").assert(spoken)
            compose.onNodeWithText(app.getString(R.string.player_wait_for_touch_release)).assertIsDisplayed()

            compose.runOnIdle {
                PlaybackPreparation.progress.value = PlaybackPreparation.progress.value.copy(phase = PlaybackStatus.PAUSED)
            }
            compose.onNodeWithTag("mini/control").assert(hasContentDescription(app.getString(R.string.session_resume)))
            compose.onNodeWithTag("mini/open").assertHasClickAction()
            compose.onNodeWithTag("player/progress").assert(initial)
            compose.onNodeWithTag("mini/progress").assert(initial)

            compose.runOnIdle {
                PlaybackPreparation.progress.value = PlaybackPreparation.progress.value.copy(phase = PlaybackStatus.STOPPING)
            }
            compose.onNodeWithTag("player/progress").assert(initial)
            compose.onNodeWithTag("mini/progress").assert(initial)
            compose.onNodeWithText(app.getString(R.string.player_wait_for_touch_release)).assertIsDisplayed()

            compose.runOnIdle {
                PlaybackPreparation.progress.value = PlaybackPreparation.progress.value.copy(
                    phase = PlaybackStatus.COMPLETED, completed = 8,
                )
            }
            val complete = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..1f))
            compose.onNodeWithTag("player/progress").assert(complete)
            compose.onNodeWithTag("mini/progress").assert(complete)
            compose.onNodeWithText(app.getString(R.string.player_wait_for_touch_release)).assertDoesNotExist()
        } finally {
            instrumentation.runOnMainSync {
                PlaybackPreparation.activeInput = previousInput
                PlaybackPreparation.progress.value = previousProgress
            }
        }
    }
}
