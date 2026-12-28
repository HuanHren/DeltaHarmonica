package com.huanhren.deltaharmonica

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.data.*
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.online.*
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import java.io.ByteArrayOutputStream
import java.util.Base64
import com.huanhren.deltaharmonica.message.MessageCode
import com.huanhren.deltaharmonica.ui.AppViewModel
import com.huanhren.deltaharmonica.ui.OnlineSongException
import com.huanhren.deltaharmonica.ui.OnlineSongStage
import com.huanhren.deltaharmonica.ui.OnlineConversionOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AzureLibraryDeviceTest {
    @Test fun downloadThenTransposeOffline() = runBlocking {
        requireIsolatedTestHost()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IsolatedTestApplication
        val dir = app.newTestDirectory("azure-download")
        val installation = app.newTestDirectory("azure-identity").resolve("dr-hydra-installation.bin")
        val layout = DefaultLayouts.create()
        fun newModel(repository: OnlineLibraryRepository) = AppViewModel(
            app.layouts, app.rootBackend, app.accessibilityBackend, app.backends,
            SongLibraryRepository(dir), app.contentResolver, rootUiAllowed = false, onlineLibrary = repository,
        )
        val entry = AzureLoopback().use { fixture ->
            val server = async(Dispatchers.IO) { fixture.serve() }
            val client = OnlineLibraryRepository(app.newTestDirectory("azure-cache"),
                OnlineLibraryConfig(installationFile = installation, azureBaseUrl = fixture.url), System::currentTimeMillis)
            val payload = client.detail("az.song_1")
            server.await()
            withContext(Dispatchers.Main) {
                newModel(client).prepareOnlineSong(payload.entry, payload, layout, false, {}, { _, _ -> })
            }
            payload.entry
        }
        assertFalse(installation.exists())
        assertEquals("fixture-install", AzureInstallation(installation.resolveSibling("azure-installation.bin")).read())
        val blocked = OnlineLibraryRepository(app.newTestDirectory("azure-no-network"),
            OnlineLibraryConfig(azureBaseUrl = "http://example.invalid/v1"), System::currentTimeMillis)
        withContext(Dispatchers.Main) {
            val model = newModel(blocked)
            val item = model.prepareOnlineSong(entry, null, layout, true, {
                assertNotEquals(OnlineSongStage.DOWNLOADING, it)
            }, { _, _ -> }, options = OnlineConversionOptions(MonophonyPolicy.HIGHEST_NOTE, 2))
            val original = SongLibraryRepository(dir).readScript(item.id).events.single()
            val transposed = requireNotNull(model.midiWorkspace.report).script.events.single()
            assertEquals(original.midiNote + 2, transposed.midiNote)
            assertTrue(model.midiWorkspace.protectedSong)
        }
    }

    @Test fun retiredSourcesAndPrivateFilesSurviveReopen() = runBlocking {
        requireIsolatedTestHost()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IsolatedTestApplication
        val prefs = app.getSharedPreferences("overlay_music", Context.MODE_PRIVATE)
        val saved = prefs.getString("online_source", null)
        val favorites = prefs.getString("favorites", null)
        try {
            val old = OnlineEntry("mg.old", "Test", "", "", emptyList(), 0, 120.0, 500, 1, 1)
            prefs.edit().putString("online_source", "midicn-game")
                .putString("favorites", kotlinx.serialization.json.Json.encodeToString(listOf(old))).commit()
            val selected = MusicCenterPreferences(app)
            assertEquals(OnlineSource.AZURE, selected.source.value)
            assertEquals(old, selected.favorites[old.id])
            assertTrue(selected.toggleFavorite(old))
            assertFalse(old.id in MusicCenterPreferences(app).favorites)
            val dir = app.newTestDirectory("azure-private")
            val repo = SongLibraryRepository(dir)
            val raw = Base64.getUrlDecoder().decode("c3HzCGZ8wMzAyPAglpGBhQXEYLYBAA")
            val layout = DefaultLayouts.create()
            val script = OnlineSongConverter.convertCompressed(raw, "test.dfhs", MonophonyPolicy.HIGHEST_NOTE,
                0, requireNotNull(layout.profile), layout).script
            val item = repo.addOnline("test", raw, script, emptyList(), OnlineSongOrigin("az.song_1", 1, "azure"))
            val legacy = repo.addOnline("test", raw, script, emptyList(), OnlineSongOrigin("mg.old", 1, "midicn-game"))
            assertFalse(dir.resolve(item.id).resolve("original").readBytes().contentEquals(raw))
            assertNotEquals(item.id, legacy.id)
            val reopened = SongLibraryRepository(dir)
            assertEquals(script, reopened.readScript(item.id))
            assertEquals(script, reopened.readScript(legacy.id))
            assertArrayEquals(raw, reopened.readOriginal(item.id))
            assertEquals(1, LibraryBackup.write(ByteArrayOutputStream(), reopened, BackupSettings()))
            // Simulate an unreadable cached item after the index has already loaded.
            dir.resolve(item.id).resolve(item.playbackScriptArtifact).writeBytes(byteArrayOf(0))
            withContext(Dispatchers.Main) {
                val model = AppViewModel(app.layouts, app.rootBackend, app.accessibilityBackend, app.backends,
                    reopened, app.contentResolver, rootUiAllowed = false, onlineLibrary = OnlineLibraryRepository(
                        app.newTestDirectory("azure-blocked"), OnlineLibraryConfig(azureBaseUrl = "http://example.invalid/v1"),
                        System::currentTimeMillis))
                val stages = mutableListOf<OnlineSongStage>()
                val error = runCatching {
                    model.prepareOnlineSong(old.copy(id = "az.song_1"), null, layout, true,
                        onStage = { stages += it }, onProgress = { _, _ -> })
                }.exceptionOrNull()
                assertEquals(MessageCode.AZURE_OFFLINE_UNREADABLE, (error as OnlineSongException).code)
                assertFalse(OnlineSongStage.DOWNLOADING in stages)
            }
            val publicKey = AzureCrypto.Exchange()
            assertEquals(32, publicKey.derive(AzureCrypto.Exchange().encoded).size)
        } finally {
            prefs.edit().putString("online_source", saved).putString("favorites", favorites).commit()
        }
    }
}
