package com.huanhren.deltaharmonica

import androidx.activity.compose.setContent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import com.huanhren.deltaharmonica.data.DownloadDocuments
import com.huanhren.deltaharmonica.data.SongLibraryRepository
import com.huanhren.deltaharmonica.ui.DownloadPreferences
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import com.huanhren.deltaharmonica.ui.PlayerTransport
import com.huanhren.deltaharmonica.ui.CatalogFeedTabs
import com.huanhren.deltaharmonica.playback.PlaybackStatus
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.online.AzureApi
import com.huanhren.deltaharmonica.online.OnlineLibraryConfig
import com.huanhren.deltaharmonica.online.OnlineCatalog
import com.huanhren.deltaharmonica.online.OnlineLibraryException
import com.huanhren.deltaharmonica.online.ChartPosition
import com.huanhren.deltaharmonica.online.HydraFeed
import com.huanhren.deltaharmonica.online.CatalogRequest
import com.huanhren.deltaharmonica.online.OnlineEntry
import com.huanhren.deltaharmonica.online.OnlineIndex
import com.huanhren.deltaharmonica.online.OnlineScore
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.overlay.MusicCenterPreferences
import com.huanhren.deltaharmonica.ui.OnlineConversionOptions
import com.huanhren.deltaharmonica.ui.OnlineDownloadStatus
import com.huanhren.deltaharmonica.ui.OnlineLibraryContent
import com.huanhren.deltaharmonica.ui.OnlineSongStage
import com.huanhren.deltaharmonica.ui.theme.DeltaTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.basic.Scaffold

@RunWith(AndroidJUnit4::class)
class OnlineLibraryUiDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val score = OnlineEntry(
        id = "score-test", title = "竹林 Melody", composer = "Test Composer", uploader = "Test Uploader",
        tags = listOf("轻音乐"), difficulty = 2, bpm = 120.0, durationMs = 2800, noteCount = 8, updatedAt = 10,
    )
    private val alternate = score.copy(id = "score-alt", title = "Rainfall")
    private val catalog = OnlineCatalog(
        entries = listOf(score, alternate), stale = false,
        index = OnlineIndex(1, 2, 10, mapOf("0" to 2)),
    )

    @Before fun startHost() {
        requireIsolatedTestHost()
        startIsolatedMainActivity()
    }

    @After fun closeHost() = closeIsolatedActivities()

    @Test fun previewFeedAndTransportReflectOnlyHostState() {
        val feed = mutableStateOf(HydraFeed.LATEST)
        val phase = mutableStateOf(PlaybackStatus.PLAYING)
        var requested: HydraFeed? = null
        var stops = 0
        setContent {
            androidx.compose.foundation.layout.Column {
                CatalogFeedTabs(feed.value) { requested = it }
                PlayerTransport(phase.value, {}, phase.value == PlaybackStatus.PLAYING, false) { stops++ }
            }
        }
        awaitTag("online/feed/LATEST")
        compose.onNodeWithTag("online/feed/DAY").performClick()
        compose.onNodeWithTag("online/feed/LATEST").assertIsSelected()
        compose.onNodeWithTag("player/stop").performClick()
        compose.runOnIdle {
            assertEquals(HydraFeed.DAY, requested)
            assertEquals(1, stops)
            feed.value = HydraFeed.DAY
            phase.value = PlaybackStatus.STOPPING
        }
        compose.onNodeWithTag("online/feed/DAY").assertIsSelected()
        compose.onNodeWithTag("player/stop").assertIsNotEnabled()
        compose.onNodeWithTag("player/start").assertIsNotEnabled()
    }

    @Test fun opensOnlineLibraryFromLocalLibraryAndReturns() {
        awaitTag("nav/library")
        compose.onNodeWithTag("nav/library").performClick()
        awaitTag("library/online")
        compose.onNodeWithTag("library/online").performClick()
        awaitTag("online/library")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val overlay = MusicCenterPreferences(context)
        val previous = overlay.source.value
        val next = if (previous == OnlineSource.TDHP) OnlineSource.ORIGINAL else OnlineSource.TDHP
        try {
            awaitTag("online/source")
            compose.onNodeWithTag("online/source").assertIsDisplayed().performClick()
            val option = context.getString(next.label)
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText(option)).fetchSemanticsNodes().isNotEmpty()
            }
            captureStudioFrame(compose, "online-source-picker")
            compose.onNodeWithText(option).performClick()
            compose.waitUntil(timeoutMillis = 5_000) { overlay.source.value == next }
            assertEquals(next, MusicCenterPreferences(context).source.value)
            compose.onNodeWithTag("online/back").performClick()
            awaitTag("library/list")
        } finally {
            compose.runOnIdle { overlay.selectSource(previous) }
        }
    }

    @Test fun sourcePickerKeepsNativePrecisionCatalogWithoutWebsiteShortcut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = MusicCenterPreferences(context).source.value
        awaitTag("nav/library")
        compose.onNodeWithTag("nav/library").performClick()
        awaitTag("library/online")
        compose.onNodeWithTag("library/online").performClick()
        awaitTag("online/source")
        val selector = compose.onNodeWithTag("online/source")
        selector.performTouchInput { down(center) }
        try {
            compose.mainClock.advanceTimeBy(200)
            captureStudioFrame(compose, "online-source-pressed")
        } finally {
            selector.performTouchInput { up() }
        }
        val option = context.getString(OnlineSource.PRECISION.label)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText(option)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Precision MIDI · 官网").assertDoesNotExist()
        compose.onNodeWithText("Precision MIDI · Website").assertDoesNotExist()
        assertEquals(source, MusicCenterPreferences(context).source.value)
    }

    @Test fun precisionMidiBrowserActionUsesOfficialTagAndHasVisibleFailureState() {
        var requested = ""
        setContent {
            com.huanhren.deltaharmonica.ui.PrecisionMidiScreen(
                onBack = {},
                onImport = {},
                launchExternal = {
                    requested = it
                    throw IllegalArgumentException("No browser in this fixture")
                },
            )
        }
        awaitTag("precision-midi/open")
        compose.onNodeWithTag("precision-midi/open").performClick()
        awaitTag("precision-midi/browser-error")
        compose.onNodeWithTag("precision-midi/browser-error").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(com.huanhren.deltaharmonica.online.PrecisionMidiCatalog.deltaForcePage, requested)
        }
    }

    @Test fun favoritesStayInSyncBetweenAppAndOverlay() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val appPreferences = MusicCenterPreferences(context)
        val overlayPreferences = MusicCenterPreferences(context)
        val fixture = score.copy(id = "favorite-ui-regression")
        val downloaded = score.copy(id = "favorite-ui-primary")
        compose.runOnIdle {
            if (fixture.id in overlayPreferences.favorites) overlayPreferences.toggleFavorite(fixture)
            try {
                overlayPreferences.toggleFavorite(fixture)
                assertTrue(fixture.id in appPreferences.favorites)
                appPreferences.toggleFavorite(downloaded, setOf(downloaded.id, fixture.id))
                assertFalse(fixture.id in overlayPreferences.favorites)
                assertFalse(downloaded.id in overlayPreferences.favorites)

                val storage = context.applicationContext.getSharedPreferences("overlay_music", android.content.Context.MODE_PRIVATE)
                val previous = storage.getString("favorites", null)
                val damaged = "[{"
                try {
                    storage.edit().putString("favorites", damaged).apply()
                    assertFalse(appPreferences.toggleFavorite(fixture))
                    assertFalse(overlayPreferences.toggleFavorite(downloaded, setOf(downloaded.id, fixture.id)))
                    assertEquals(damaged, storage.getString("favorites", null))
                } finally {
                    storage.edit().putString("favorites", previous).apply()
                }
            } finally {
                if (fixture.id in overlayPreferences.favorites) overlayPreferences.toggleFavorite(fixture)
            }
        }
    }

    @Test fun reconnectOnlyRetriesWhileCatalogHasFailed() {
        val opening = mutableStateOf(1L)
        var attempts = 0
        val loader: suspend (CatalogRequest, Boolean) -> OnlineCatalog = { _, _ ->
            if (++attempts <= 2) throw OnlineLibraryException(
                OnlineLibraryException.Kind.UNAUTHORIZED, "expired", reconnectHydra = true)
            catalog
        }
        setContent {
            OnlineLibraryContent(
                downloaded = emptyMap(), canPrepare = true,
                loadCatalog = { error("unexpected") }, loadPage = loader,
                loadDetail = { _, _, _ -> error("unexpected") }, clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> }, onBack = {}, onPlay = {},
                source = OnlineSource.ORIGINAL, appOpening = opening.value,
            )
        }
        awaitTag("online/retry-catalog")
        compose.onNodeWithTag("online/retry-catalog").performClick()
        compose.runOnIdle { assertEquals(2, attempts); opening.value++ }
        awaitTag("online/song/score-test")
        compose.runOnIdle { opening.value++ }
        compose.runOnIdle { assertEquals(3, attempts) }
        compose.onNodeWithTag("online/options").performClick()
        awaitTag("online/network")
    }

    @Test fun retryAzureUpdateUsesDownloadedBytes() {
        val remote = score.copy(id = "az.song_1")
        val api = AzureApi(OnlineLibraryConfig(azureBaseUrl = "http://example.invalid/v1"), System::currentTimeMillis)
        var loads = 0
        var attempts = 0
        setContent {
            OnlineLibraryContent(
                source = OnlineSource.AZURE, azure = api, onSource = {},
                downloaded = mapOf(remote.id to OnlineDownloadStatus(1, defaultOptions)),
                canPrepare = true, loadCatalog = { catalog.copy(entries = listOf(remote)) },
                loadDetail = { _, force, _ ->
                    assertTrue(force)
                    loads++
                    OnlineScore(remote, "fixture", false)
                },
                clearCache = {},
                prepare = { _, payload, _, update, stage, _, _ ->
                    assertTrue(update)
                    assertEquals("fixture", payload?.payload)
                    stage(OnlineSongStage.SAVING)
                    if (++attempts == 1) error("local storage unavailable")
                },
                onBack = {}, onPlay = {},
            )
        }
        awaitTag("online/song/az.song_1")
        compose.onNodeWithTag("online/song/az.song_1").performClick()
        detailAction("online/update").performClick()
        detailAction("online/retry-transfer").performClick()
        compose.waitForIdle()
        assertEquals(2, attempts)
        assertEquals(1, loads)
    }

    @Test fun searchSelectDownloadRetryAndPlay() {
        // A legal remote tag must never share the synthetic "all tags" LazyRow key.
        val tagged = catalog.copy(entries = listOf(score.copy(tags = listOf("all")), alternate))
        val downloads = mutableStateOf(emptyMap<String, OnlineDownloadStatus>())
        val downloadRelease = CompletableDeferred<Unit>()
        var attempts = 0
        var starts = 0
        var loadCalls = 0
        var downloadOptions: OnlineConversionOptions? = null
        setContent {
            OnlineLibraryContent(
                downloaded = downloads.value,
                canPrepare = true,
                loadCatalog = { tagged },
                onSource = {},
                favorites = mapOf(score.id to score),
                onToggleFavorite = { false },
                loadDetail = { _, _, _ ->
                    loadCalls++
                    OnlineScore(score, "fixture", false)
                },
                clearCache = {},
                prepare = { entry, _, play, _, stage, progress, options ->
                    if (!play) {
                        attempts++
                        downloadOptions = options
                        stage(OnlineSongStage.DOWNLOADING)
                        progress(64, 128)
                        if (attempts == 1) {
                            downloadRelease.await()
                            error("Test download failed")
                        }
                        stage(OnlineSongStage.SAVING)
                        downloads.value = mapOf(entry.id to OnlineDownloadStatus(entry.updatedAt, options ?: defaultOptions))
                    }
                },
                onBack = {},
                onPlay = { starts++ },
            )
        }

        awaitTag("online/song/score-test")
        awaitTag("online/tag/all")
        val allLabel = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.online_all_tags)
        captureStudioFrame(compose, "online-catalog-loaded")
        // The first row matches both states. It must stay visible even on the first
        // frame after tapping a chip, before a background search can finish.
        compose.mainClock.autoAdvance = false
        try {
            repeat(6) { step ->
                if (step % 2 == 0) compose.onNodeWithTag("online/tag/all").performClick()
                else compose.onNodeWithText(allLabel).performClick()
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithTag("online/loading").assertDoesNotExist()
                compose.onNodeWithTag("online/song/score-test").assertIsDisplayed()
            }
            repeat(4) { step ->
                val tab = if (step % 2 == 0) "online/favorites-tab" else "online/catalog-tab"
                compose.onNodeWithTag(tab).performClick()
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithTag("online/loading").assertDoesNotExist()
                compose.onNodeWithTag("online/song/score-test").assertIsDisplayed()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitTag("online/tag/all")
        compose.onNodeWithTag("online/tag/all").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("online/song/score-alt")).fetchSemanticsNodes().isEmpty()
        }
        awaitTag("online/song/score-test")
        compose.onNodeWithTag("online/tag/all").performClick()
        awaitTag("online/song/score-alt")
        captureStudioFrame(compose, "online-catalog")
        compose.onNodeWithTag("online/search").performTextInput("  竹林 MELODY  ")
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("online/song/score-alt")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("online/song/score-alt").assertDoesNotExist()
        compose.onNodeWithTag("online/song/score-test").performClick()
        awaitTag("online/details")
        compose.runOnIdle { assertEquals("Opening details must not fetch score data", 0, loadCalls) }
        detailAction("online/conversion-options").performClick()
        awaitTag("online/apply-conversion")
        compose.onNodeWithText("+").performClick()
        compose.onNodeWithTag("online/apply-conversion").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("online/apply-conversion")).fetchSemanticsNodes().isEmpty()
        }
        detailAction("online/download").performClick()
        awaitTag("online/transfer")
        detailAction("online/transfer").assertIsDisplayed()
        downloadRelease.complete(Unit)
        detailAction("online/retry-transfer").performClick()
        awaitTag("online/downloaded")
        detailAction("online/play").performClick()
        compose.runOnIdle {
            assertEquals(2, attempts)
            assertEquals(1, starts)
            assertEquals(1, loadCalls)
            assertEquals(defaultOptions.copy(transpose = 1), downloadOptions)
        }
    }

    @Test fun downloadSettingsShowDefaultAndConfirmFolderBeforeChangingIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tree = android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic%2FTest")
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                    options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, tree)
                }
            }
        }
        val store = object : DownloadDocuments {
            override fun connect(tree: String) = Unit
            override fun create(tree: String, name: String, bytes: ByteArray): String = error("No downloads")
            override fun read(document: String): ByteArray = error("No downloads")
            override fun remove(document: String) = error("No downloads")
        }
        val root = (context.applicationContext as IsolatedTestApplication).runDirectory.resolve("download-test")
        val songs = SongLibraryRepository(root, documents = store)
        setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                DownloadPreferences(songs)
            }
        }
        val current = context.getString(R.string.download_use_default)
        compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText(current)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(root.absolutePath).assertIsDisplayed()
        compose.onNodeWithTag("studio/settings/downloads").performClick()
        awaitTag("downloads/target")
        assertEquals(null, kotlinx.coroutines.runBlocking { songs.downloadDirectory() })
        compose.onNodeWithText(context.getString(R.string.download_apply)).performClick()
        val restore = context.getString(R.string.download_restore)
        compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText(restore)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(tree.toString(), kotlinx.coroutines.runBlocking { songs.downloadDirectory() })
        compose.onNodeWithText(restore).performClick()
        awaitTag("downloads/target")
        compose.onNodeWithText(context.getString(R.string.download_apply)).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText(current)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(null, kotlinx.coroutines.runBlocking { songs.downloadDirectory() })
    }

    @Test fun pullingFromTheTopRefreshesTheSelectedSourceOnce() {
        val requests = mutableListOf<Boolean>()
        val release = CompletableDeferred<Unit>()
        val loader: suspend (CatalogRequest, Boolean) -> OnlineCatalog = { request, force ->
            assertEquals(null, request.cursor)
            requests.add(force)
            if (force) release.await()
            catalog
        }
        setContent {
            OnlineLibraryContent(
                source = OnlineSource.TDHP, downloaded = emptyMap(), canPrepare = true,
                loadCatalog = { error("Unexpected catalog load") }, loadPage = loader,
                loadDetail = { _, _, _ -> error("No prefetch") }, clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> }, onBack = {}, onPlay = {},
            )
        }
        awaitTag("online/song/score-test")
        val list = compose.onNodeWithTag("online/catalog-list")
        list.performTouchInput { swipeDown(durationMillis = 500) }
        compose.waitUntil(5_000) { requests.size >= 2 }
        list.performTouchInput { swipeDown(durationMillis = 500) }
        compose.runOnIdle {
            assertEquals(listOf(false, true), requests)
            release.complete(Unit)
        }
        awaitTag("online/song/score-test")
    }

    @Test fun staticSourceWaitsForScrollAndDoesNotOfferHydraCharts() {
        val calls = mutableListOf<String?>()
        val loader: suspend (CatalogRequest, Boolean) -> OnlineCatalog = { request, _ ->
            calls += request.cursor
            val first = request.cursor == null
            val ids = if (first) 1..50 else 51..100
            catalog.copy(entries = ids.map { score.copy(id = "td.s$it", title = "曲谱 $it") },
                nextCursor = if (first) "second" else "third")
        }
        setContent {
            OnlineLibraryContent(
                source = OnlineSource.TDHP, downloaded = emptyMap(), canPrepare = true, onSource = {},
                loadCatalog = { error("Do not load the whole source") }, loadPage = loader,
                loadDetail = { _, _, _ -> error("No prefetch") }, clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> }, onBack = {}, onPlay = {},
            )
        }
        awaitTag("online/song/td.s1")
        compose.onNodeWithTag("online/feed/DAY").assertDoesNotExist()
        val list = compose.onNodeWithTag("online/catalog-list")
        list.performScrollToIndex(45)
        compose.runOnIdle { assertEquals(listOf<String?>(null), calls) }
        list.performTouchInput { swipeUp(durationMillis = 400) }
        // An immediate response allows the fling to carry on past row 51.
        compose.runOnIdle { assertEquals(listOf(null, "second"), calls) }
        list.performScrollToNode(hasTestTag("online/song/td.s51"))
        compose.onNodeWithTag("online/song/td.s51").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, calls.size) }
    }

    @Test fun azureIsDefaultAndSupportsRollingCharts() {
        val calls = mutableListOf<CatalogRequest>()
        val loader: suspend (CatalogRequest, Boolean) -> OnlineCatalog = { request, _ ->
            calls += request
            catalog.copy(entries = listOf(score.copy(id = "az.song_1")))
        }
        setContent {
            OnlineLibraryContent(
                downloaded = emptyMap(), canPrepare = true, onSource = {},
                loadCatalog = { error("use pager") }, loadPage = loader,
                loadDetail = { _, _, _ -> error("never prefetch") }, clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> }, onBack = {}, onPlay = {},
            )
        }
        awaitTag("online/feed/play")
        compose.onNodeWithTag("online/feed/play").performClick()
        awaitTag("online/period/week")
        compose.onNodeWithTag("online/period/week").performClick()
        compose.waitUntil(5_000) { calls.lastOrNull()?.feed == HydraFeed.PLAY_WEEK }
        compose.onNodeWithTag("online/feed/like").performClick()
        compose.waitUntil(5_000) { calls.lastOrNull()?.feed == HydraFeed.LIKE_WEEK }
    }

    @Test fun drHydraScrollFetchesOneMorePageAndChartSearchKeepsRank() {
        val calls = mutableListOf<CatalogRequest>()
        val pageReady = CompletableDeferred<Unit>()
        val songs = (1..100).map { score.copy(id = "song_$it", title = "曲谱 $it") }
        fun batch(start: Int) = catalog.copy(entries = songs.drop(start).take(50),
            nextCursor = if (start == 0) "second" else "third")
        val loader: suspend (CatalogRequest, Boolean) -> OnlineCatalog = { request, _ ->
            calls += request
            when (request.feed) {
                HydraFeed.LATEST -> if (request.cursor == null) batch(0) else {
                    pageReady.await()
                    batch(50)
                }
                HydraFeed.DAY -> catalog.copy(chart = mapOf(score.id to ChartPosition(1, 3.0),
                    alternate.id to ChartPosition(2, 2.5)))
                HydraFeed.WEEK -> catalog.copy(entries = listOf(alternate),
                    chart = mapOf(alternate.id to ChartPosition(1, 22.49)))
                else -> error("Unexpected Azure feed")
            }
        }
        setContent {
            OnlineLibraryContent(
                downloaded = emptyMap(), canPrepare = true, onSource = {}, onToggleFavorite = { false },
                source = OnlineSource.ORIGINAL,
                loadCatalog = { error("Must not preload the full catalog") }, loadPage = loader,
                loadDetail = { _, _, _ -> error("Do not prefetch scores") }, clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> }, onBack = {}, onPlay = {},
            )
        }
        awaitTag("online/song/song_1")
        val list = compose.onNodeWithTag("online/catalog-list")
        list.performScrollToIndex(45)
        compose.runOnIdle { assertEquals(listOf(CatalogRequest()), calls) }
        list.performTouchInput { swipeUp(durationMillis = 400) }
        awaitTag("online/appending")
        compose.onNodeWithTag("online/song/song_50").assertIsDisplayed()
        pageReady.complete(Unit)
        awaitTag("online/song/song_51")
        compose.onNodeWithTag("online/song/song_50").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(null, "second"), calls.map { it.cursor }) }
        list.performScrollToIndex(0)
        compose.onNodeWithTag("online/feed/DAY").performClick()
        awaitTag("online/song/score-alt")
        captureStudioFrame(compose, "hydra-daily")
        compose.onNodeWithTag("online/search").performTextInput("Rain")
        compose.waitUntil(5000) { compose.onAllNodes(hasTestTag("online/song/score-test")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("#2").assertIsDisplayed()
        compose.onNodeWithTag("online/feed/WEEK").performClick()
        compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText("#1")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(HydraFeed.LATEST, HydraFeed.LATEST, HydraFeed.DAY, HydraFeed.WEEK),
            calls.map { it.feed }) }
    }

    @Test fun cachedCatalogAndDownloadedDetailsPlayWithoutDetailRequest() {
        var detailRequests = 0
        var starts = 0
        setContent {
            OnlineLibraryContent(
                downloaded = mapOf(score.id to OnlineDownloadStatus(score.updatedAt, defaultOptions)),
                canPrepare = true,
                loadCatalog = { catalog.copy(stale = true) },
                loadDetail = { _, _, _ -> detailRequests++; error("Device is offline") },
                clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> },
                onBack = {},
                onPlay = { starts++ },
            )
        }

        awaitTag("online/cached")
        compose.onNodeWithTag("online/catalog-list").performScrollToNode(hasTestTag("online/song/score-test"))
        compose.onNodeWithTag("online/song/score-test").performClick()
        detailAction("online/play").performClick()
        compose.runOnIdle {
            assertEquals(0, detailRequests)
            assertEquals(1, starts)
        }
        compose.onNodeWithTag("online/back").performClick()
        awaitTag("online/catalog-list")
    }

    @Test fun returningToCatalogCancelsAnExplicitDownload() {
        val requestCancelled = CompletableDeferred<Unit>()
        setContent {
            OnlineLibraryContent(
                downloaded = emptyMap(),
                canPrepare = true,
                loadCatalog = { catalog },
                loadDetail = { _, _, _ ->
                    try {
                        awaitCancellation()
                    } finally {
                        requestCancelled.complete(Unit)
                    }
                },
                clearCache = {},
                prepare = { _, _, _, _, _, _, _ -> },
                onBack = {},
                onPlay = {},
            )
        }

        awaitTag("online/song/score-test")
        compose.onNodeWithTag("online/song/score-test").performClick()
        awaitTag("online/details")
        compose.onNodeWithTag("online/transfer").assertDoesNotExist()
        detailAction("online/download").performClick()
        awaitTag("online/transfer")
        compose.onNodeWithTag("online/back").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { requestCancelled.isCompleted }
        awaitTag("online/catalog-list")
    }

    private fun setContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            resumedIsolatedActivity().setContent {
                DeltaTheme {
                    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0)) { content() }
                }
            }
        }
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun detailAction(tag: String) = compose.onNodeWithTag(tag).also {
        awaitTag("online/details")
        compose.onNodeWithTag("online/details").performScrollToNode(hasTestTag(tag))
    }

    private companion object {
        val defaultOptions = OnlineConversionOptions(MonophonyPolicy.HIGHEST_NOTE, 0)
    }
}
