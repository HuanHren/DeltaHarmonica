package com.huanhren.deltaharmonica.online

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineLibraryRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private lateinit var server: HttpServer
    private val executor = Executors.newCachedThreadPool()
    private lateinit var cache: File
    private lateinit var config: OnlineLibraryConfig
    private var now = 1_000_000L

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.start()
        cache = temporary.newFolder()
        config = OnlineLibraryConfig(
            baseUrl = "http://127.0.0.1:${server.address.port}/harmonica",
            legacyJsonp = true,
            connectTimeoutMs = 500,
            readTimeoutMs = 500,
            retryDelayMs = 5,
        )
    }

    @After
    fun stopServer() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun repository(settings: OnlineLibraryConfig = config) =
        OnlineLibraryRepository(cache, settings) { now }

    private fun hydra(store: InstallationStore): DrHydraApi {
        val settings = config.copy(baseUrl = "http://127.0.0.1:${server.address.port}/v1", legacyJsonp = false)
        return DrHydraApi(settings, OnlineLibraryClient(settings) { now }, store)
    }

    private class MemoryStore(var saved: String? = null) : InstallationStore {
        var reads = 0
        var writes = 0
        var readBlocked = false
        var writeBlocked = false
        private fun blocked(): Nothing =
            throw OnlineLibraryException(OnlineLibraryException.Kind.INSTALLATION_STORAGE, "storage unavailable")

        override fun read(): String? {
            reads++
            if (readBlocked) blocked()
            return saved
        }

        override fun write(token: String) {
            writes++
            if (writeBlocked) blocked()
            saved = token
        }
    }

    @Test fun reopeningSavedDirectoryUsesNoNetworkUntilRefreshOrNewPage() = runBlocking {
        val settings = config.copy(legacyJsonp = false, baseUrl = "http://127.0.0.1:${server.address.port}/v1")
        val calls = AtomicInteger()
        server.createContext("/v1/installations") { it.reply("""{"installationToken":"private-install"}""") }
        server.createContext("/v1/sessions/exchange") { it.reply("""{"accessToken":"private-session"}""") }
        server.createContext("/v1/scores") {
            val id = calls.incrementAndGet()
            it.reply("""{"scores":[{"id":"song_$id","title":"Moon","composer":"","uploader":"artist","avatar":"","tags":[],"difficulty":1,"bpm":115,"durationMs":1120,"noteCount":12,"updatedAt":10}],"nextCursor":"page-$id"}""", noStore = true)
        }
        val repo = repository(settings)
        val first = repo.page(OnlineSource.ORIGINAL, CatalogRequest(), false)
        val next = CatalogRequest(cursor = first.nextCursor)
        repo.page(OnlineSource.ORIGINAL, next, false)
        repeat(2) { repo.page(OnlineSource.ORIGINAL, CatalogRequest(query = "private-search"), false) }
        val reopened = repository(settings)
        val preview = reopened.page(OnlineSource.ORIGINAL, CatalogRequest(), false)
        assertEquals("song_1", preview.entries.single().id)
        assertEquals(first.nextCursor, preview.nextCursor)
        assertEquals("song_2", reopened.page(OnlineSource.ORIGINAL, next, false).entries.single().id)
        assertEquals(3, calls.get())
        assertTrue(reopened.timings.value.isEmpty())
        assertFalse(cache.listFiles()!!.any { it.readText().contains("private-") })
        assertFalse(repo.timings.value.toString().contains("private-"))
        assertEquals(HydraStage.CATALOG, repo.timings.value.last().stage)
        reopened.page(OnlineSource.ORIGINAL, CatalogRequest(), true)
        assertEquals(4, calls.get())
        reopened.page(OnlineSource.ORIGINAL, next, false)
        assertEquals(5, calls.get())
        reopened.clearCache()
        assertTrue(cache.listFiles()!!.isEmpty())
        reopened.page(OnlineSource.ORIGINAL, CatalogRequest(), false)
        assertEquals(6, calls.get())
    }

    @Test fun failedRefreshKeepsReadableRowsAndClearingDuringLoadDoesNotRestoreThem() = runBlocking {
        val directory = HydraDirectory(OnlineLibraryCache(cache))
        val request = CatalogRequest()
        val first = OnlineEntry("song_a", "Moon", "", "", emptyList(), 1, 100.0, 1100, 10, 1)
        val page = OnlineCatalog(listOf(first), false, OnlineIndex(1, 1, 1, emptyMap()))
        directory.open(request, false, 0) { page }
        val failure = error {
            directory.open(request, true, 0) {
                throw OnlineLibraryException(OnlineLibraryException.Kind.TIMEOUT, "timeout")
            }
        }
        assertEquals(OnlineLibraryException.Kind.TIMEOUT, failure.kind)
        assertEquals(page, directory.open(request, false, 0) { error("unexpected network") })
        directory.open(request, true, 0) {
            directory.clear()
            page
        }
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test fun expiringAccessRefreshesOnceOnDemandEvenWithConcurrentReads() = runBlocking {
        val exchanges = AtomicInteger()
        server.createContext("/v1/sessions/exchange") {
            it.reply("""{"accessToken":"session-${exchanges.incrementAndGet()}","expiresIn":300}""")
        }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        val api = hydra(MemoryStore("existing"))
        api.catalog(true)
        now += 200_000
        api.catalog(true)
        assertEquals(1, exchanges.get())
        now += 90_000
        List(3) { async { api.catalog(true) } }.forEach { it.await() }
        assertEquals(2, exchanges.get())
    }

    @Test fun openingAppReusesHealthySessionWithoutRegisteringAgain() = runBlocking {
        val exchanges = AtomicInteger()
        val installs = AtomicInteger()
        server.createContext("/v1/installations") {
            installs.incrementAndGet()
            it.reply("""{"installationToken":"stable"}""")
        }
        server.createContext("/v1/sessions/exchange") {
            if (it.requestBody.reader().readText() != """{"installationToken":"stable"}""") it.reply("", 400)
            else it.reply("""{"accessToken":"fresh-${exchanges.incrementAndGet()}"}""")
        }
        val received = java.util.concurrent.ConcurrentLinkedQueue<String>()
        server.createContext("/v1/scores") {
            received.add(it.requestHeaders.getFirst("Authorization"))
            it.reply("""{"scores":[]}""")
        }
        val repo = repository(config.copy(legacyJsonp = false, baseUrl = "http://127.0.0.1:${server.address.port}/v1"))
        repo.onAppOpened()
        assertEquals(0, installs.get())
        repo.catalog(true)
        repo.catalog(true)
        repo.onAppOpened()
        assertEquals(1, exchanges.get())
        List(3) { i -> async { repo.hydraPage(CatalogRequest(query = "test$i"), true) } }.forEach { it.await() }
        assertEquals(1, installs.get())
        assertEquals(1, exchanges.get())
        assertEquals(List(5) { "Bearer fresh-1" }, received.toList())
    }

    @Test fun restoreEitherCopyAfterExchangeAndRegisterOnceOnlyWhenBothLost() = runBlocking {
        val installs = AtomicInteger()
        server.createContext("/v1/installations") {
            installs.incrementAndGet()
            it.reply("""{"installationToken":"new"}""")
        }
        var reject = true
        server.createContext("/v1/sessions/exchange") {
            if (reject) it.reply("", 401) else it.reply("""{"accessToken":"access"}""")
        }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        val primary = MemoryStore("old")
        val secondary = MemoryStore()
        fun reopen() = hydra(MirroredInstallationStore(primary, secondary))
        assertEquals(OnlineLibraryException.Kind.UNAUTHORIZED, error { reopen().catalog(true) }.kind)
        assertEquals(0, secondary.writes)
        reject = false
        reopen().catalog(true)
        assertEquals("old", secondary.saved)
        assertEquals(0, primary.writes)
        primary.saved = null
        reopen().catalog(true)
        assertEquals("old", primary.saved)
        assertEquals(1, secondary.writes)
        assertEquals(0, installs.get())
        primary.saved = null
        secondary.saved = null
        secondary.writeBlocked = true
        val api = reopen()
        api.catalog(true)
        assertEquals("new", primary.saved)
        secondary.writeBlocked = false
        List(4) { async { api.catalog(true) } }.forEach { it.await() }
        assertEquals("new", secondary.saved)
        assertEquals(2, primary.writes)
        reopen().catalog(true)
        assertEquals(1, installs.get())
    }

    @Test fun temporarilyInaccessibleCopyNeverCausesReplacementOrSignup() = runBlocking {
        val installs = AtomicInteger()
        server.createContext("/v1/installations") { installs.incrementAndGet(); it.reply("", 403) }
        server.createContext("/v1/sessions/exchange") { it.reply("""{"accessToken":"access"}""") }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        val primary = MemoryStore("old").apply { readBlocked = true }
        val secondary = MemoryStore()
        val api = hydra(MirroredInstallationStore(primary, secondary))
        assertEquals(OnlineLibraryException.Kind.INSTALLATION_STORAGE, error { api.catalog(true) }.kind)
        secondary.saved = "old"
        api.catalog(true)
        assertEquals(0, primary.writes)
        assertEquals(0, installs.get())
    }

    @Test fun rejectedRetryIsDiscardedAndManualReconnectUsesNewAccess() = runBlocking {
        val exchanges = AtomicInteger()
        val store = MemoryStore("existing")
        server.createContext("/v1/sessions/exchange") {
            it.reply("""{"accessToken":"access-${exchanges.incrementAndGet()}"}""")
        }
        val reads = AtomicInteger()
        server.createContext("/v1/scores") {
            reads.incrementAndGet()
            if (it.requestHeaders.getFirst("Authorization") == "Bearer access-3") it.reply("""{"scores":[]}""")
            else it.reply("", 401)
        }
        val api = hydra(store)
        val failure = error { api.catalog(true) }
        assertTrue(failure.reconnectHydra)
        assertEquals(2, reads.get())
        api.catalog(true)
        assertEquals(3, reads.get())
        assertEquals(0, store.writes)
    }

    @Test fun rateLimitDoesNotSuggestChangingIdentityOrStartAnotherSession() = runBlocking {
        val exchanges = AtomicInteger()
        server.createContext("/v1/sessions/exchange") {
            exchanges.incrementAndGet()
            it.reply("""{"accessToken":"same"}""")
        }
        server.createContext("/v1/scores") { it.reply("", 429, retryAfter = "600") }
        val api = hydra(MemoryStore("existing"))
        repeat(2) {
            val failure = error { api.catalog(true) }
            assertEquals(OnlineLibraryException.Kind.RATE_LIMITED, failure.kind)
            assertFalse(failure.reconnectHydra)
        }
        assertEquals(1, exchanges.get())
    }

    @Test fun concurrentRecoveryCommitsOnlyAfterExchangeAndReusesAcrossRestarts() = runBlocking {
        val store = MemoryStore()
        val installs = AtomicInteger()
        val exchanges = AtomicInteger()
        server.createContext("/v1/installations") {
            installs.incrementAndGet()
            it.reply("""{"installationToken":"fresh"}""")
        }
        server.createContext("/v1/sessions/exchange") {
            if (exchanges.incrementAndGet() == 1) it.reply("", 503)
            else it.reply("""{"accessToken":"access"}""")
        }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        val api = hydra(store)
        assertEquals(OnlineLibraryException.Kind.SERVER, error { api.catalog(true) }.kind)
        assertEquals(0, store.writes)
        List(4) { async { api.catalog(true) } }.forEach { it.await() }
        assertEquals("fresh", store.saved)
        hydra(store).catalog(true)
        assertEquals(1, installs.get())
        assertEquals(1, store.writes)
        assertEquals(3, exchanges.get())
    }

    @Test fun failedEncryptedSaveDoesNotBlockCatalogOrCauseRepeatedRegistrations() = runBlocking {
        val store = MemoryStore().apply { writeBlocked = true }
        val installs = AtomicInteger()
        server.createContext("/v1/installations") {
            installs.incrementAndGet()
            it.reply("""{"installationToken":"fresh"}""")
        }
        server.createContext("/v1/sessions/exchange") { it.reply("""{"accessToken":"access"}""") }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        val api = hydra(store)
        api.catalog(true)
        assertEquals(null, store.saved)
        store.writeBlocked = false
        api.catalog(true)
        assertEquals("fresh", store.saved)
        assertEquals(1, installs.get())
        assertEquals(2, store.writes)
    }

    @Test fun timedOutExchangeRetriesOnceWithSameInstallationAndNoExtraSignup() = runBlocking {
        val store = MemoryStore()
        val installs = AtomicInteger()
        val exchanges = AtomicInteger()
        server.createContext("/v1/installations") {
            installs.incrementAndGet()
            it.reply("""{"installationToken":"fresh"}""")
        }
        server.createContext("/v1/sessions/exchange") {
            val body = it.requestBody.reader().readText()
            if (body != """{"installationToken":"fresh"}""") it.reply("", 400)
            else if (exchanges.incrementAndGet() == 1) {
                Thread.sleep(850)
                it.close()
            } else it.reply("""{"accessToken":"access"}""")
        }
        server.createContext("/v1/scores") { it.reply("""{"scores":[]}""") }
        hydra(store).catalog(true)
        assertEquals(1, installs.get())
        assertEquals(2, exchanges.get())
        assertEquals("fresh", store.saved)
    }

    @Test fun temporaryReadErrorAndServerRejectionDoNotReplaceExistingIdentity() = runBlocking {
        val store = MemoryStore("existing").apply { readBlocked = true }
        val installs = AtomicInteger()
        server.createContext("/v1/installations") { installs.incrementAndGet(); it.reply("", 403) }
        server.createContext("/v1/sessions/exchange") { it.reply("", 401) }
        val api = hydra(store)
        assertEquals(OnlineLibraryException.Kind.INSTALLATION_STORAGE, error { api.catalog(true) }.kind)
        store.readBlocked = false
        assertEquals(OnlineLibraryException.Kind.UNAUTHORIZED, error { api.catalog(true) }.kind)
        assertEquals(0, installs.get())
        assertEquals(0, store.writes)
        assertEquals("existing", store.saved)
    }

    @Test
    fun originalUsesAuthenticatedPagesAndBinaryScoreWhenLegacyIndexReturns418() = runBlocking {
        server.createContext("/v1/index.js") { it.reply("", 418) }
        val exchanges = AtomicInteger()
        val installs = AtomicInteger()
        server.createContext("/v1/installations") {
            if (it.requestMethod == "POST" && it.requestBody.reader().readText() == "{}") {
                installs.incrementAndGet()
                it.reply("""{"installationToken":"sample-install"}""", noStore = true)
            } else it.reply("", 400)
        }
        server.createContext("/v1/sessions/exchange") {
            if (it.requestMethod == "POST" && it.requestBody.reader().readText() == """{"installationToken":"sample-install"}""") {
                it.reply("""{"accessToken":"session-${exchanges.incrementAndGet()}"}""", noStore = true)
            } else it.reply("", 400)
        }
        val one = """{"id":"song_0","title":"Moon","composer":"A","uploader":"B","avatar":"","tags":["游戏"],"difficulty":1,"bpm":115,"durationMs":1120.5,"noteCount":12,"updatedAt":10}"""
        val two = one.replace("song_0", "song_a").replace("Moon", "三角洲").replace(":10}", ":20}")
        val pages = AtomicInteger()
        server.createContext("/v1/scores") {
            when {
                it.requestHeaders.getFirst("Authorization") != "Bearer session-2" -> it.reply("", 401)
                it.requestURI.path == "/v1/scores/song_a/content" -> it.reply("abc", noStore = true)
                it.requestURI.path == "/v1/scores/song_a" -> it.reply("""{"score":$two}""", noStore = true)
                !it.requestURI.rawQuery.startsWith("limit=50&") -> it.reply("", 400)
                it.requestURI.rawQuery.contains("q=Moon%2B") -> it.reply("""{"scores":[$one]}""")
                pages.incrementAndGet() > 2 -> it.reply("", 400)
                it.requestURI.rawQuery.contains("cursor=a%2Bb%2F%3D") ->
                    it.reply("""{"scores":[$two],"nextCursor":null}""", noStore = true)
                else -> it.reply("""{"scores":[$one],"nextCursor":"a+b/="}""", noStore = true)
            }
        }
        val repo = repository(OnlineLibraryConfig(baseUrl = "http://127.0.0.1:${server.address.port}/v1"))
        val catalog = repo.catalog(OnlineSource.ORIGINAL)
        assertEquals("Opening a library must stop after the first successful page", 1, pages.get())
        assertEquals(listOf("song_0"), catalog.entries.map { it.id })
        assertEquals(1121L, catalog.entries.first().durationMs)
        val secondPage = repo.hydraPage(CatalogRequest(cursor = catalog.nextCursor), false)
        assertEquals(listOf("song_a"), secondPage.entries.map { it.id })
        assertEquals(null, secondPage.nextCursor)
        val found = repo.hydraPage(CatalogRequest(query = "Moon+"), false)
        assertEquals("Moon", found.entries.single().title)
        assertEquals(2, pages.get())
        val score = repo.detail(secondPage.entries.single())
        assertEquals("三角洲", score.entry.title)
        assertEquals("YWJj", score.payload)
        assertEquals(1, installs.get())
        assertEquals(2, exchanges.get())
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun dayAndWeekUseTheirOwnRankAndKeepPositionsDuringSearch() = runBlocking {
        server.createContext("/v1/installations") { it.reply("""{"installationToken":"example"}""") }
        server.createContext("/v1/sessions/exchange") { it.reply("""{"accessToken":"session"}""") }
        val one = """{"id":"song_a","title":"Moon","composer":"","uploader":"","avatar":"","tags":[],"difficulty":1,"bpm":115,"durationMs":1120,"noteCount":12,"updatedAt":10}"""
        val two = one.replace("song_a", "song_b").replace("Moon", "River")
        server.createContext("/v1/rankings") {
            val window = when (it.requestURI.rawQuery) {
                "window=day&limit=50" -> "day"
                "window=week&limit=50" -> "week"
                else -> return@createContext it.reply("", 400)
            }
            val first = if (window == "day") one else two
            val second = if (window == "day") two else one
            it.reply("""{"window":"$window","entries":[{"rank":1,"points":9,"score":$first},{"rank":2,"points":7.5,"score":$second}]}""")
        }
        val repo = repository(OnlineLibraryConfig(baseUrl = "http://127.0.0.1:${server.address.port}/v1"))
        val day = repo.hydraPage(CatalogRequest(HydraFeed.DAY), false)
        val week = repo.hydraPage(CatalogRequest(HydraFeed.WEEK), false)
        assertEquals("Moon", day.entries.first().title)
        assertEquals("River", week.entries.first().title)
        val match = day.search("River").single()
        assertEquals(ChartPosition(2, 7.5), day.chart[match.id])
        assertEquals(null, week.nextCursor)
    }

    @Test
    fun catalogMergesPopulatedShardsAndSupportsLocalFilteringSortingAndPages() = runBlocking {
        val indexCalls = AtomicInteger()
        route("index") { indexCalls.incrementAndGet(); reply(index) }
        route("catalog/0") { reply(shard("0", first)) }
        route("catalog/a") { reply(shard("a", second)) }

        val repo = repository()
        val catalog = repo.catalog()
        assertEquals(2, catalog.index.count)
        assertEquals(listOf("song_a", "song_0"), catalog.entries.map(OnlineEntry::id))
        assertEquals(listOf("song_0"), catalog.search("  CELINE ").map(OnlineEntry::id))
        assertEquals(listOf("song_a"), catalog.search("上传者", tag = "游戏").map(OnlineEntry::id))
        assertEquals(listOf("song_0"), catalog.page(page = 1, pageSize = 1).map(OnlineEntry::id))
        assertEquals(listOf("song_0", "song_a"), catalog.search("", sort = OnlineSort.DIFFICULTY).map(OnlineEntry::id))
        assertTrue(catalog.search("没有").isEmpty())
        assertEquals(catalog, repository().catalog())
        assertEquals(1, indexCalls.get())
    }

    @Test
    fun refreshChecksIndexAndReusesUnchangedShardsThenFallsBackOffline() = runBlocking {
        val indexCalls = AtomicInteger()
        val shardCalls = AtomicInteger()
        route("index") { indexCalls.incrementAndGet(); reply(index, maxAge = 1) }
        route("catalog/0") { shardCalls.incrementAndGet(); reply(shard("0", first)) }
        route("catalog/a") { shardCalls.incrementAndGet(); reply(shard("a", second)) }
        val repo = repository()
        val catalog = repo.catalog()
        now += 1001
        assertEquals(catalog, repo.catalog())
        assertEquals(2, indexCalls.get())
        assertEquals(2, shardCalls.get())
        server.stop(0)
        assertTrue(repository().catalog(force = true).stale)
        repo.clearCache()
        assertEquals(OnlineLibraryException.Kind.NETWORK, error { repository().catalog() }.kind)
    }

    @Test
    fun detailIsFetchedOnDemandAndSameIdRequestsShareTheFlight() = runBlocking {
        val calls = AtomicInteger()
        route("score/song_a") {
            calls.incrementAndGet()
            Thread.sleep(80)
            reply(detail)
        }
        val repo = repository()
        val firstCall = async { repo.detail("song_a", force = true) }
        val secondCall = async { repo.detail("song_a", force = true) }
        assertEquals(firstCall.await(), secondCall.await())
        assertEquals("YWJj", secondCall.await().payload)
        assertEquals(1, calls.get())
        assertFalse(repository().detail("song_a").stale)
        assertEquals(1, calls.get())
        assertEquals(OnlineLibraryException.Kind.INVALID_ID, error { repo.detail("../bad") }.kind)
    }

    @Test
    fun boundedRetryTreats429And5xxAsTransientAnd404AsRemoved() = runBlocking {
        val calls = AtomicInteger()
        route("score/song_a") {
            when (calls.incrementAndGet()) {
                1 -> reply("", 429, retryAfter = "0")
                2 -> reply("", 503)
                3 -> reply(detail)
                else -> reply("", 404)
            }
        }
        val repo = repository()
        assertEquals("song_a", repo.detail("song_a").entry.id)
        assertEquals(OnlineLibraryException.Kind.NOT_FOUND, error { repo.detail("song_a", force = true) }.kind)
        assertEquals(4, calls.get())
        assertEquals(OnlineLibraryException.Kind.NOT_FOUND, error { repo.detail("song_a") }.kind)

        val failures = AtomicInteger()
        route("score/song_0") { failures.incrementAndGet(); reply("", 500) }
        assertEquals(OnlineLibraryException.Kind.SERVER, error { repo.detail("song_0") }.kind)
        assertEquals(3, failures.get())
    }

    @Test
    fun refusedOriginalDoesNotRetryOrPreventSwitchingLibraries() = runBlocking {
        val calls = AtomicInteger()
        route("index") { calls.incrementAndGet(); reply("", 418) }
        val repo = OnlineLibraryRepository(cache, config, { now }) { _, _, _, _, _ ->
            val tree = """{"sha":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","tree":[{"type":"blob","path":"src/DeltaHarmonica/scores/试奏.txt"}]}"""
            OnlineLibraryClient.Response(tree.toByteArray(), 1000L)
        }
        val problem = error { repo.catalog(OnlineSource.ORIGINAL) }
        assertEquals(OnlineLibraryException.Kind.REFUSED, problem.kind)
        assertEquals(1, calls.get())
        assertEquals("试奏", repo.catalog(OnlineSource.TDHP).entries.single().title)
    }

    @Test
    fun singleAttemptMirrorReportsTimeoutWhenAResponseNeverFinishes() = runBlocking {
        val calls = AtomicInteger()
        route("slow") {
            calls.incrementAndGet()
            sendResponseHeaders(200, 0)
            repeat(60) {
                responseBody.write(65)
                responseBody.flush()
                Thread.sleep(20)
            }
        }
        val client = OnlineLibraryClient(config.copy(connectTimeoutMs = 150, readTimeoutMs = 150)) { now }
        val problem = error {
            client.readUrl("${config.baseUrl}/slow.js", "catalog", 128, 1000, false, attempts = 1)
        }
        assertEquals(OnlineLibraryException.Kind.TIMEOUT, problem.kind)
        assertEquals(1, calls.get())
    }

    @Test
    fun timeoutStopsAfterBoundedRetries() = runBlocking {
        val calls = AtomicInteger()
        route("score/song_a") {
            calls.incrementAndGet()
            Thread.sleep(300)
            reply(detail)
        }
        val problem = error { repository(config.copy(readTimeoutMs = 60)).detail("song_a") }
        assertEquals(OnlineLibraryException.Kind.TIMEOUT, problem.kind)
        assertEquals(3, calls.get())
    }

    @Test
    fun cancellingLastWaiterCancelsInFlightRequestAndDoesNotPublishCache() = runBlocking {
        val requested = CountDownLatch(1)
        val released = CountDownLatch(1)
        val calls = AtomicInteger()
        route("score/song_a") {
            if (calls.incrementAndGet() == 1) {
                requested.countDown()
                released.await(2, TimeUnit.SECONDS)
            }
            reply(detail)
        }
        val repo = repository()
        val work = launch { repo.detail("song_a") }
        withTimeout(3000) { while (requested.count > 0) delay(10) }
        work.cancelAndJoin()
        val result = withTimeout(3000) { repo.detail("song_a") }
        released.countDown()
        assertEquals("song_a", result.entry.id)
        assertEquals(2, calls.get())
    }

    @Test
    fun forcedRefreshWaitsForOrdinaryRequestAndSharesOneNewResponse() = runBlocking {
        val requested = CountDownLatch(1)
        val released = CountDownLatch(1)
        val calls = AtomicInteger()
        route("score/song_a") {
            if (calls.incrementAndGet() > 1) {
                assertEquals("no-cache", requestHeaders.getFirst("Cache-Control"))
                reply(detail.replace("YWJj", "ZGVm"))
            } else {
                requested.countDown()
                released.await(4, TimeUnit.SECONDS)
                reply(detail)
            }
        }
        val repo = repository(config.copy(readTimeoutMs = 5000))
        val ordinary = async { repo.detail("song_a") }
        withTimeout(3000) { while (requested.count > 0) delay(5) }
        val refreshes = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) { repo.detail("song_a", force = true) }
        }
        released.countDown()
        assertEquals("YWJj", ordinary.await().payload)
        refreshes.forEach { assertEquals("ZGVm", it.await().payload) }
        assertEquals("ZGVm", repo.detail("song_a").payload)
        assertEquals(2, calls.get())
    }

    @Test
    fun clearedCacheDoesNotRejoinAnOlderDetailRequest() = runBlocking {
        val requested = CountDownLatch(1)
        val released = CountDownLatch(1)
        val calls = AtomicInteger()
        route("score/song_a") {
            if (calls.incrementAndGet() == 1) {
                requested.countDown()
                released.await(4, TimeUnit.SECONDS)
                reply(detail)
            } else {
                reply(detail.replace("YWJj", "ZGVm"))
            }
        }
        val repo = repository(config.copy(readTimeoutMs = 5000))
        val old = async { repo.detail("song_a") }
        try {
            withTimeout(3000) { while (requested.count > 0) delay(5) }
            repo.clearCache()
            val fresh = async { repo.detail("song_a") }
            withTimeout(3000) { while (calls.get() < 2) delay(5) }
            assertEquals("ZGVm", fresh.await().payload)
        } finally {
            released.countDown()
        }
        assertEquals("YWJj", old.await().payload)
        assertEquals("ZGVm", repo.detail("song_a").payload)
        assertEquals(2, calls.get())
    }

    @Test
    fun corruptCacheAndMismatchedDetailCannotBeReused() = runBlocking {
        val calls = AtomicInteger()
        route("score/song_a") { calls.incrementAndGet(); reply(detail) }
        val repo = repository()
        repo.detail("song_a")
        cache.walkTopDown().single(File::isFile).appendText("broken")
        assertEquals("song_a", repository().detail("song_a").entry.id)
        assertEquals(2, calls.get())
        route("score/song_0") {
            reply(detail.replace("score/song_a", "score/song_0"))
        }
        assertEquals(OnlineLibraryException.Kind.PROTOCOL, error { repo.detail("song_0") }.kind)
    }

    @Test
    fun noStoreResponseIsNotRetained() = runBlocking {
        val calls = AtomicInteger()
        route("score/song_a") { calls.incrementAndGet(); reply(detail, noStore = true) }
        repository().detail("song_a")
        repository().detail("song_a")
        assertEquals(2, calls.get())
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    private suspend fun error(block: suspend () -> Any): OnlineLibraryException = try {
        block()
        throw AssertionError("Expected OnlineLibraryException")
    } catch (error: OnlineLibraryException) {
        error
    }

    private fun route(key: String, handler: HttpExchange.() -> Unit) {
        server.createContext("/harmonica/$key.js") { request ->
            try {
                request.handler()
            } finally {
                request.close()
            }
        }
    }

    private fun HttpExchange.reply(
        value: String,
        code: Int = 200,
        maxAge: Int = 300,
        noStore: Boolean = false,
        retryAfter: String? = null,
    ) {
        responseHeaders.set("Cache-Control", if (noStore) "private, no-store" else "public, max-age=$maxAge")
        retryAfter?.let { responseHeaders.set("Retry-After", it) }
        val bytes = value.toByteArray()
        sendResponseHeaders(code, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun shard(id: String, rows: String) = """__dfh("catalog/$id",{"r":[$rows]});"""

    private val index = """__dfh("index",{"v":1,"n":2,"t":30,"s":{"0":1,"2":0,"a":1}});"""
    private val first = """["song_0","Moon","Celine","Player","",["轻音乐"],1,115,1120,12,10]"""
    private val second = """["song_a","三角洲","作曲者","上传者","",["游戏"],3,125.5,2000,60,20]"""
    private val detail = """__dfh("score/song_a",{"i":"song_a","t":"三角洲","c":"作曲者","u":"上传者","a":"","g":["游戏"],"d":3,"b":125.5,"l":2000,"n":60,"m":20,"p":"YWJj"});"""
}
