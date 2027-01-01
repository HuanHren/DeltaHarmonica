package com.huanhren.deltaharmonica

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.online.OnlineLibraryConfig
import com.huanhren.deltaharmonica.online.OnlineLibraryRepository
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.overlay.GameMusicCenter
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.overlay.OverlayStyle
import com.huanhren.deltaharmonica.ui.AppViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GameMusicCenterRankingsDeviceTest {
    @Test fun hydraRankingsAreVisibleAndSelectableWithoutOpeningAMenu() = runBlocking {
        requireIsolatedTestHost()
        startIsolatedMainActivity()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as IsolatedTestApplication
        val prefs = MusicCenterPreferences(app)
        val previousSource = prefs.source.value
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var center: GameMusicCenter? = null
        try {
            val view = withContext(Dispatchers.Main) {
                // No production registration, catalog fetch or music access in this UI regression.
                val repo = OnlineLibraryRepository(
                    app.newTestDirectory("overlay-ranking-cache"),
                    OnlineLibraryConfig(
                        baseUrl = "http://127.0.0.1:1/v1",
                        azureBaseUrl = "http://127.0.0.1:1/v1",
                        connectTimeoutMs = 200, readTimeoutMs = 200, retryDelayMs = 0,
                    ), System::currentTimeMillis,
                )
                val model = AppViewModel(app.layouts, app.rootBackend, app.accessibilityBackend, app.backends,
                    SongLibraryRepository(app.newTestDirectory("overlay-ranking-songs")),
                    app.contentResolver, rootUiAllowed = false, onlineLibrary = repo)
                prefs.selectSource(OnlineSource.ORIGINAL)
                val activity = resumedIsolatedActivity()
                GameMusicCenter(OverlayStyle(activity, app.preferences.appearance.value), model, scope,
                    prefs, { DefaultLayouts.create() }, {}, {}).also {
                    center = it
                    activity.setContentView(it.view)
                    it.show(duringPlayback = false)
                }.view
            }
            instrumentation.waitForIdleSync()
            fun buttons(): List<Button> = descendants(view).filterIsInstance<Button>().filter { it.isShown }.toList()
            val expected = listOf(R.string.hydra_latest, R.string.hydra_day, R.string.hydra_week)
                .map(view.context::getString)
            withContext(Dispatchers.Main) {
                assertTrue("Expected three directly visible Dr-hydra feeds: ${buttons().map { it.text }}",
                    expected.all { title -> buttons().any { it.text.toString() == title } })
                assertEquals(expected.first(), buttons().single { it.text.toString() in expected && it.isSelected }.text.toString())
                for (title in expected.drop(1) + expected.first()) {
                    assertTrue(buttons().single { it.text.toString() == title }.performClick())
                    assertEquals(title, buttons().single { it.text.toString() in expected && it.isSelected }.text.toString())
                }
                prefs.selectSource(OnlineSource.AZURE)
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 3_000
            while (withContext(Dispatchers.Main) {
                val visible = buttons().map { it.text.toString() }
                view.context.getString(R.string.azure_latest) !in visible ||
                    visible.any { it in expected.drop(1) }
            }) {
                check(android.os.SystemClock.elapsedRealtime() < deadline) { "Azure selector did not update" }
                delay(25)
            }
            withContext(Dispatchers.Main) {
                assertTrue(buttons().none { it.text.toString() in expected.drop(1) })
            }
        } finally {
            withContext(Dispatchers.Main) {
                center?.dispose()
                prefs.selectSource(previousSource)
                scope.cancel()
            }
            closeIsolatedActivities()
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
