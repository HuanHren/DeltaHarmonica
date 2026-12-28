package com.huanhren.deltaharmonica.online

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class AzureApiTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}/v1"
    private val publicKeys = mutableSetOf<String>()
    private val keys = mutableMapOf<String, ByteArray>()
    private val installs = AtomicInteger()
    private val contents = AtomicInteger()
    private val plays = AtomicInteger()
    private val likes = AtomicInteger()
    private val charts = AtomicInteger()
    private val raw = Base64.getUrlDecoder().decode("c3HzCGZ8wMzAyPAglpGBhQXEYLYBAA")
    private val entry = """{"id":"song_1","title":"A","composer":"","uploader":"","avatar":"","tags":[],"difficulty":1,"bpm":120,"durationMs":500,"noteCount":1,"updatedAt":10,"downloadCount":5,"playCount":123,"likeCount":9,"likedByMe":false}"""
    private var mode = ""
    private val repository by lazy {
        OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(azureBaseUrl = base), System::currentTimeMillis)
    }

    // Independent server fixture uses X.509 import and the final bytes of a DER encoded key.
    private fun exchange(body: String): String {
        val request = Json.parseToJsonElement(body).jsonObject
        require(request.getValue("installationToken").jsonPrimitive.content == "device")
        val encoded = request.getValue("clientPublicKey").jsonPrimitive.content
        require(encoded.length == 87 && publicKeys.add(encoded))
        val peer = Base64.getUrlDecoder().decode(encoded)
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val der = pair.public.encoded
        val pub = der.takeLast(65).toByteArray()
        val client = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der.copyOf(der.size - 65) + peer))
        val secret = KeyAgreement.getInstance("ECDH").run { init(pair.private); doPhase(client, true); generateSecret() }
        val salt = MessageDigest.getInstance("SHA-256").digest(peer + pub)
        fun mac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256")); doFinal(data)
        }
        val token = "token${publicKeys.size}"
        keys[token] = mac(mac(salt, secret), "dh-library session key v1".toByteArray() + 1.toByte())
        val wire = Base64.getUrlEncoder().withoutPadding().encodeToString(pub)
        return """{"accessToken":"$token","sessionId":"s-$token","installationId":"${if (mode == "switch") "other" else "inst"}","expiresIn":3600,"serverPublicKey":"$wire","encryption":"aes-256-gcm-v1","dailyDownloadQuota":50}"""
    }

    private fun packet(token: String): ByteArray {
        val dek = ByteArray(32).also(SecureRandom()::nextBytes)
        fun seal(key: ByteArray, message: ByteArray, label: String): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            cipher.updateAAD("dh-library-$label-v1|song_1|s-$token".toByteArray())
            return cipher.iv + cipher.doFinal(message)
        }
        return "DHENC1".toByteArray() + seal(keys.getValue(token), dek, "dek-wrap") + seal(dek, raw, "content")
    }

    @Before fun start() {
        server.createContext("/v1/") { call ->
            val path = call.requestURI.path.substringAfter("/v1/")
            val auth = call.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ")
            fun send(body: String, code: Int = 200) {
                val bytes = body.toByteArray()
                call.sendResponseHeaders(code, bytes.size.toLong())
                call.responseBody.use { it.write(bytes) }
            }
            when {
                path == "installations" -> {
                    installs.incrementAndGet()
                    send("""{"installationToken":"device"}""")
                }
                path == "sessions/exchange" -> {
                    val result = exchange(call.requestBody.reader().readText())
                    if (mode == "exchangeCut" && publicKeys.size == 1) call.close() else send(result)
                }
                auth == null || auth !in keys -> send("{}", 401)
                mode == "switch" && auth == "token1" -> send("{}", 401)
                path == "scores" -> send("""{"scores":[$entry]}""")
                path == "scores/song_1" && mode == "badLike" && likes.get() > 0 ->
                    send("""{"score":${entry.replace("false", "true")}}""")
                path == "scores/song_1" -> send("""{"score":$entry}""")
                path == "scores/song_1/content" -> {
                    val n = contents.incrementAndGet()
                    when {
                        mode == "unavailable" -> {
                            call.responseHeaders.add("Retry-After", "0")
                            send("{}", 503)
                        }
                        mode == "quota" -> send("""{"code":"QUOTA_EXCEEDED","limit":50,"used":50,"resetAt":4102444800000}""",429)
                        mode == "double" && n == 1 -> send("{}",401)
                        mode == "double" || (mode == "refresh" && n == 1) -> send("""{"code":"ENCRYPTION_REQUIRED"}""",426)
                        else -> {
                            val bytes = packet(auth)
                            if (mode == "tag") bytes[bytes.lastIndex]++
                            if (mode == "wrap") bytes[65]++
                            if (mode != "noheader") call.responseHeaders.add("x-dh-encryption","aes-256-gcm-v1")
                            call.sendResponseHeaders(200, bytes.size.toLong() + if (mode == "cut") 1 else 0)
                            runCatching { call.responseBody.use { it.write(bytes) } }
                        }
                    }
                }
                path == "rankings" -> {
                    charts.incrementAndGet()
                    val q = call.requestURI.query.split("&").associate { it.substringBefore("=") to it.substringAfter("=") }
                    require(q["limit"] == "50")
                    send("""{"type":"${q["type"]}","period":"${q["period"]}","entries":[{"rank":1,"count":7,"points":99,"score":$entry}]}""")
                }
                path == "scores/song_1/like" && call.requestMethod == "POST" -> {
                    likes.incrementAndGet()
                    if (mode == "badLike") send("{}") else send("""{"ok":true,"liked":true,"likeCount":45}""")
                }
                path == "scores/song_1/like" && call.requestMethod == "DELETE" -> send("""{"ok":true,"liked":false,"likeCount":44}""")
                path == "scores/song_1/plays" && call.requestMethod == "POST" -> {
                    plays.incrementAndGet()
                    send("""{"ok":true,"counted":false,"playCount":123,"countedToday":3,"dailyCap":3}""", if(mode == "expired") 401 else 200)
                }
                else -> send("{}",404)
            }
        }
        server.start()
    }

    @After fun stop() { server.stop(0) }

    @Test fun metadataNeverSpendsQuotaAndConcurrentDownloadsShareOneRequest() = runBlocking {
        val entry = repository.catalog(OnlineSource.AZURE).entries.single()
        assertEquals("az.song_1", entry.id)
        assertEquals(0, contents.get())
        val result = List(8) { async { repository.detail(entry) } }.awaitAll()
        result.forEach { assertArrayEquals(raw, DfhsDecoder.decodeBase64(it.payload)) }
        assertEquals(1, contents.get())
        assertEquals(1, installs.get())
    }

    @Test fun refreshReusesInstallationWithNewPublicKey() = runBlocking {
        mode = "refresh"
        assertEquals(1, repository.detail("az.song_1").entry.noteCount)
        assertEquals(2, contents.get())
        assertEquals(2, publicKeys.size)
        assertEquals(1, installs.get())
    }

    @Test fun noImplicitSecondDownload() = runBlocking {
        for (scenario in listOf("double", "tag", "wrap", "noheader", "cut", "unavailable", "quota")) {
            mode = scenario
            contents.set(0)
            val failure = runCatching { repository.detail("az.song_1") }.exceptionOrNull()
            assertTrue("$scenario: $failure", failure is OnlineLibraryException)
            assertEquals(scenario, if (scenario == "double") 2 else 1, contents.get())
        }
        assertEquals(1, installs.get())
    }
    @Test fun allNineChartsAndLikeNeverChangesFavorite() = runBlocking {
        for (type in listOf("download", "play", "like")) for (period in listOf("day", "week", "all")) {
            val feed = HydraFeed.entries.single { it.type == type && it.window == period }
            val page = repository.page(OnlineSource.AZURE, CatalogRequest(feed), false)
            assertEquals(7L, page.chart.getValue("az.song_1").count)
            assertEquals(123L, repository.azure.stats.value.getValue("az.song_1").playCount)
        }
        repository.azure.setLiked("az.song_1", true)
        assertEquals(45L, repository.azure.stats.value.getValue("az.song_1").likeCount)
        repository.azure.setLiked("az.song_1", false)
        assertEquals(false, repository.azure.stats.value.getValue("az.song_1").likedByMe)
        assertEquals(0, contents.get())
    }

    @Test fun exchangeTransportRetryUsesFreshPair() = runBlocking {
        mode = "exchangeCut"
        repository.azure.metadata("az.song_1")
        assertEquals(2, publicKeys.size)
        assertEquals(1, installs.get())
    }

    @Test fun unknownLikeResultRefreshesMetadataAndInvalidatesChart() = runBlocking {
        mode = "badLike"
        val query = CatalogRequest(HydraFeed.entries.first { it.type == "like" })
        repository.azure.page(query, false)
        val id = "az.song_1"
        assertTrue(runCatching { repository.azure.setLiked(id, true) }.exceptionOrNull() is OnlineLibraryException)
        assertTrue(repository.azure.stats.value.getValue(id).likedByMe)
        repository.azure.page(query, false)
        assertEquals(2, charts.get())
        assertEquals(1, likes.get())
    }

    @Test fun changingInstallationDiscardsPersonalState() = runBlocking {
        val id = "az.song_1"
        mode = "quota"
        assertTrue(runCatching { repository.detail(id) }.isFailure)
        List(5) { async { repository.azure.setLiked(id, true) } }.awaitAll()
        assertEquals(1, likes.get())
        assertNotNull(repository.azure.quota.value)
        mode = "switch"
        repository.azure.metadata(id)
        assertEquals(2, publicKeys.size)
        assertFalse(repository.azure.stats.value.getValue(id).likedByMe)
        assertNull(repository.azure.quota.value)
    }

    @Test fun playsNeverReplay() = runBlocking {
        repository.azure.reportPlay("az.song_1")
        mode = "expired"
        repository.azure.reportPlay("az.song_1")
        assertEquals(2, plays.get())
        assertEquals(0, contents.get())
    }

    @Test fun concurrentRejectionAndLateBodyAreBoundToTheOriginalSession() = runBlocking {
        val sessions = AzureSessionStore(AzureHttp(base), null, System::currentTimeMillis)
        val first = sessions.acquire()
        val encrypted = packet(first.token)
        val rotated = List(10) { async(Dispatchers.IO) { sessions.acquire(first) } }.awaitAll()
        assertTrue(rotated.all { it === rotated.first() })
        assertEquals(2, publicKeys.size)
        assertEquals(1, installs.get())
        assertArrayEquals(raw, AzureCrypto.open(first, "song_1", encrypted))
        assertTrue(runCatching { AzureCrypto.open(first, "song_2", encrypted) }.isFailure)
        assertTrue(runCatching { AzureCrypto.open(rotated.first(), "song_1", encrypted) }.isFailure)
        for (size in listOf(94, 196703)) {
            assertThrows(IllegalArgumentException::class.java) {
                AzureCrypto.open(first, "song_1", encrypted.copyOf(size))
            }
        }
    }

    @Test fun quotaBlocksNewContentButNotCatalogOrLikes() = runBlocking {
        mode = "quota"
        repeat(2) {
            val failure = runCatching { repository.detail("az.song_1") }.exceptionOrNull() as OnlineLibraryException
            assertEquals(DownloadQuota(50, 50, 4102444800000), failure.quota)
        }
        assertEquals(1, contents.get())
        assertEquals(1, repository.catalog(OnlineSource.AZURE).entries.size)
        repository.azure.setLiked("az.song_1", true)
        assertEquals(true, repository.azure.stats.value.getValue("az.song_1").likedByMe)
    }

    @Test fun blockedInstallationNeverRegisters() = runBlocking {
        val store = object : InstallationStore {
            override fun read(): String? = throw OnlineLibraryException(OnlineLibraryException.Kind.INSTALLATION_STORAGE, "busy")
            override fun write(token: String) = error("unexpected write")
        }
        val sessions = AzureSessionStore(AzureHttp(base), store, System::currentTimeMillis)
        assertTrue(runCatching { sessions.acquire() }.exceptionOrNull() is OnlineLibraryException)
        assertEquals(0, installs.get())
    }

    @Test fun productionBaseUsesHttpsAndEndsAtApiVersion() {
        val endpoint = java.net.URI(OnlineLibraryConfig().azureBaseUrl)
        assertEquals("https", endpoint.scheme)
        assertNotNull(endpoint.host)
        assertEquals("/v1", endpoint.path)
        assertNull(endpoint.query)
        assertNull(endpoint.fragment)
    }

    @Test fun publicHttpDisabledBeforeRegistration() = runBlocking {
        val api = AzureApi(OnlineLibraryConfig(azureBaseUrl = "http://example.invalid/v1"), System::currentTimeMillis)
        val error = runCatching { api.page(CatalogRequest(), false) }.exceptionOrNull()
        assertEquals(OnlineLibraryException.Kind.AZURE_UNAVAILABLE, (error as OnlineLibraryException).kind)
    }

    @Test fun hkdfMatchesRfc5869() {
        val output = AzureCrypto.hkdf(ByteArray(22) { 11 }, ByteArray(13) { it.toByte() }, ByteArray(10) { (240 + it).toByte() })
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf", output.toHexString())
    }
}
