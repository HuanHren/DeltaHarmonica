package com.huanhren.deltaharmonica.online

import java.net.URLEncoder
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The v1 service returns JSON metadata and a separate raw Deflate DFHS1 stream. */
internal class DrHydraApi(
    private val config: OnlineLibraryConfig,
    private val client: OnlineLibraryClient,
    private val store: InstallationStore? = config.installationFile?.let(::DrHydraInstallation),
) {
    private val base = config.baseUrl.trimEnd('/')
    private val auth = Mutex()
    private var installation: String? = null
    private var pendingSave = false
    private class Access(val token: String, val refreshAt: Long)
    private var access: Access? = null

    private suspend fun post(path: String, body: String): JsonObject {
        val result = client.readUrl("$base/$path", "session", 32 * 1024, 0, true,
            attempts = 1, jsonBody = body,
            stage = if (path == "installations") HydraStage.INSTALLATION else HydraStage.SESSION)
        return parse { Json.parseToJsonElement(result.text).jsonObject }
    }

    private suspend fun exchange(identity: String): Access {
        val body = buildJsonObject { put("installationToken", identity) }.toString()
        // An exchange can be repeated for the same installation. Never replay registration.
        val result = try {
            post("sessions/exchange", body)
        } catch (e: OnlineLibraryException) {
            if (e.kind != OnlineLibraryException.Kind.TIMEOUT && e.kind != OnlineLibraryException.Kind.NETWORK) throw e
            delay(config.retryDelayMs)
            post("sessions/exchange", body)
        }
        return parse { Access(result.token("accessToken"), refreshAt(result)) }
    }

    // Refresh on the next real request only. Opaque tokens with no expiry still use the 401 path.
    private fun refreshAt(result: JsonObject): Long {
        val now = client.nowMs()
        fun field(key: String) = (result[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
        val seconds = (field("expiresIn") ?: field("expiresInSeconds"))?.toLongOrNull()
        val absolute = field("expiresAt") ?: field("accessTokenExpiresAt") ?: field("expiresAtMs")
        val expiry = when {
            seconds != null && seconds in 1..31_536_000 -> now + seconds * 1000
            absolute != null -> absolute.toLongOrNull()?.let { if (it in 1..9_999_999_999) it * 1000 else it }
                ?: runCatching { Instant.parse(absolute).toEpochMilli() }.getOrNull()
            else -> null
        } ?: return Long.MAX_VALUE
        if (expiry <= now) return Long.MAX_VALUE
        return expiry - minOf(30_000L, (expiry - now) / 10)
    }

    // Called under auth only after the service accepted this identity. Keep the previous
    // file until then. A failed encrypted write must not break an otherwise usable session.
    private fun saveAcceptedIdentity() {
        if (!pendingSave || store == null) return
        try {
            store.write(checkNotNull(installation))
            pendingSave = false
        } catch (e: OnlineLibraryException) {
            if (e.kind != OnlineLibraryException.Kind.INSTALLATION_STORAGE) throw e
            // Keep it in memory only and retry on a later request. Never write plaintext.
        }
    }

    private suspend fun session(rejected: Access? = null): Access = auth.withLock {
        access?.takeIf { it !== rejected && client.nowMs() < it.refreshAt }?.let {
            saveAcceptedIdentity()
            return@withLock it
        }
        access = null
        // A verified in-memory identity can still repair both files during this process.
        val saved = if (store == null || pendingSave) installation else store.read()
        val identity = saved ?: installation ?: run {
            val response = post("installations", "{}")
            parse { response.token("installationToken") }.also { pendingSave = store != null }
        }
        installation = identity
        if (store?.needsRepair == true) pendingSave = true
        exchange(identity).also {
            access = it
            saveAcceptedIdentity()
        }
    }

    private suspend fun get(
        path: String,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)? = null,
    ): OnlineLibraryClient.Response {
        val content = path.endsWith("/content")
        suspend fun read(token: String) = client.readUrl(
            "$base/$path", if (content) "score/content" else "catalog",
            if (content) OnlineLibraryProtocol.MAX_PAYLOAD_CHARS * 3 / 4 else 512 * 1024,
            0, force, progress, attempts = 2,
            stage = when {
                content -> HydraStage.CONTENT
                path.startsWith("scores/") -> HydraStage.DETAIL
                else -> HydraStage.CATALOG
            },
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to if (content) "application/octet-stream" else "application/json",
            ),
        )
        var used: Access? = null
        try {
            val first = session()
            used = first
            return try {
                read(first.token)
            } catch (error: OnlineLibraryException) {
                if (error.kind != OnlineLibraryException.Kind.UNAUTHORIZED) throw error
                val refreshed = session(rejected = first)
                used = refreshed
                read(refreshed.token)
            }
        } catch (error: OnlineLibraryException) {
            when (error.kind) {
                OnlineLibraryException.Kind.UNAUTHORIZED, OnlineLibraryException.Kind.INSTALLATION_STORAGE,
                OnlineLibraryException.Kind.TIMEOUT, OnlineLibraryException.Kind.NETWORK,
                OnlineLibraryException.Kind.SERVER -> {
                    // A late failure must not evict a newer session shared by other requests.
                    if (error.kind == OnlineLibraryException.Kind.UNAUTHORIZED) {
                        auth.withLock { if (access === used) access = null }
                    }
                    throw OnlineLibraryException(error.kind, error.message.orEmpty(), error, reconnectHydra = true)
                }
                else -> throw error
            }
        }
    }

    suspend fun catalog(force: Boolean, request: CatalogRequest = CatalogRequest()): OnlineCatalog {
        val window = request.feed.window
        val path = if (window == null) {
            val query = URLEncoder.encode(request.query, "UTF-8")
            val cursor = URLEncoder.encode(request.cursor.orEmpty(), "UTF-8")
            "scores?limit=50&q=$query&cursor=$cursor"
        } else "rankings?window=$window&limit=50"
        val response = get(path, force)
        return parse {
            val page = Json.parseToJsonElement(response.text).jsonObject
            val rows = requireNotNull(page[if (window == null) "scores" else "entries"]).jsonArray
            require(rows.size <= 50)
            val chart = mutableMapOf<String, ChartPosition>()
            val entries = rows.map { row ->
                val json = row.jsonObject
                if (window == null) OnlineLibraryProtocol.apiEntry(json) else {
                    val score = OnlineLibraryProtocol.apiEntry(requireNotNull(json["score"]).jsonObject)
                    val rank = requireNotNull(json["rank"]).jsonPrimitive.int
                    val points = requireNotNull(json["points"]).jsonPrimitive.double
                    require(rank > 0 && points.isFinite() && score.id !in chart)
                    chart[score.id] = ChartPosition(rank, points)
                    score
                }
            }.distinctBy { it.id }
            val next = if (window == null) {
                val token = page["nextCursor"]?.takeUnless { it is JsonNull }?.jsonPrimitive
                require(token == null || token.isString)
                token?.content?.takeIf { it.isNotEmpty() }?.also {
                    require(it.length <= 2048 && rows.isNotEmpty() && it != request.cursor)
                }
            } else {
                require(page["window"]?.jsonPrimitive?.content == window)
                null
            }
            val index = OnlineIndex(1, entries.size, entries.maxOfOrNull { it.updatedAt } ?: 0L, emptyMap())
            OnlineCatalog(entries, page["stale"]?.jsonPrimitive?.boolean ?: false, index,
                nextCursor = next, chart = chart)
        }
    }

    suspend fun detail(id: String, force: Boolean, progress: ((Long, Long?) -> Unit)?): OnlineScore {
        require(OnlineLibraryProtocol.validId(id))
        val metadata = get("scores/$id", force)
        val entry = parse {
            val json = Json.parseToJsonElement(metadata.text).jsonObject
            OnlineLibraryProtocol.apiEntry(requireNotNull(json["score"]).jsonObject).also { require(it.id == id) }
        }
        val bytes = get("scores/$id/content", force, progress).bytes
        if (bytes.isEmpty()) throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲谱内容为空")
        return OnlineScore(entry, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes), stale = false)
    }

    private fun JsonObject.token(name: String): String {
        val value = requireNotNull(get(name)).jsonPrimitive
        require(value.isString && value.content.length in 1..8192 && value.content.all { it in '!'..'~' })
        return value.content
    }

    private inline fun <T> parse(block: () -> T): T = try {
        block()
    } catch (_: IllegalArgumentException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库响应格式无效")
    } catch (_: ClassCastException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库响应格式无效")
    }
}
