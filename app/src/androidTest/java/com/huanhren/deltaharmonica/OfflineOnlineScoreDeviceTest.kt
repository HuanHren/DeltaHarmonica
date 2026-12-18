package com.huanhren.deltaharmonica

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.model.ReferenceDisplay
import com.huanhren.deltaharmonica.online.CommunityScore
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineLibraryConfig
import com.huanhren.deltaharmonica.online.OnlineLibraryRepository
import com.huanhren.deltaharmonica.ui.AppViewModel
import com.huanhren.deltaharmonica.ui.OnlineSongStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineOnlineScoreDeviceTest {
    @Test(timeout = 30_000)
    fun savedFixtureReopensFromDiskWithoutAnyNetworkRequest() = runBlocking {
        requireIsolatedTestHost()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IsolatedTestApplication
        val directory = app.newTestDirectory("offline_score_fixture")
        val blocked = OnlineLibraryRepository(
            app.newTestDirectory("offline_score_no_network"),
            OnlineLibraryConfig(baseUrl = "https://127.0.0.1:1/no-network", retryDelayMs = 0),
            System::currentTimeMillis,
        ) { _, _, _, _, _ -> error("Fixture must not access the network") }
        val entry = OnlineEntry("sky.0123456789abcdef01234567", "Offline test", "", "Fixture",
            emptyList(), 0, 0.0, 0, 0, 1)
        val midi = "4d546864000000060000000101e04d54726b0000000d00903c608360803c0000ff2f00"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val score = CommunityScore.midi(entry, midi)
        val layout = DefaultLayouts.create().copy(referenceDisplay = ReferenceDisplay(2400, 1080))
        fun newModel() = AppViewModel(
            app.layouts, app.rootBackend, app.accessibilityBackend, app.backends,
            SongLibraryRepository(directory), app.contentResolver, rootUiAllowed = false, onlineLibrary = blocked,
        )
        withContext(Dispatchers.Main) {
            val online = newModel()
            val saved = online.prepareOnlineSong(score.entry, score, layout, play = false,
                onStage = {}, onProgress = { _, _ -> })
            val offline = newModel()
            val stages = mutableListOf<OnlineSongStage>()
            val reopened = offline.prepareOnlineSong(entry, null, layout, play = true,
                onStage = { stages += it }, onProgress = { _, _ -> })
            assertEquals(saved.id, reopened.id)
            val stored = SongLibraryRepository(directory)
            stored.refresh()
            assertEquals(1, stored.items.value.size)
            assertTrue(stages.none { it == OnlineSongStage.DOWNLOADING })
            assertEquals(60, requireNotNull(offline.midiWorkspace.report).script.events.single().midiNote)
        }
    }
}
