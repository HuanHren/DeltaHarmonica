package com.huanhren.deltaharmonica.online

import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

data class DownloadQuota(val used: Int, val limit: Int, val resetAt: Long)
internal data class AzureStats(val downloadCount: Long, val playCount: Long, val likeCount: Long, val likedByMe: Boolean)

internal class AzureApi(config: OnlineLibraryConfig, private val now: () -> Long) {
    private val http = AzureHttp(config.azureBaseUrl)
    private val sessions = AzureSessionStore(http, config.installationFile?.let {
        AzureInstallation(it.resolveSibling("azure-installation.bin"))
    }, now, ::onInstallation)
    private val mutableStats = MutableStateFlow<Map<String, AzureStats>>(emptyMap())
    val stats = mutableStats.asStateFlow()
    private val mutableQuota = MutableStateFlow<DownloadQuota?>(null)
    val quota = mutableQuota.asStateFlow()
    private val mutations = Array(32) { Mutex() }
    private val charts = mutableMapOf<HydraFeed, Pair<Long, OnlineCatalog>>()
    private var revision = 0L

    private var installation: String? = null
    private var clearedAt = 0L
    private val changedAt = mutableMapOf<String, Long>()

    @Synchronized private fun onInstallation(id: String) {
        if (installation != null && installation != id) {
            clear()
            mutableQuota.value = null
        }
        installation = id
    }

    @Synchronized fun clear() {
        clearedAt = ++revision
        changedAt.clear()
        charts.clear()
        mutableStats.value = emptyMap()
    }

    @Synchronized private fun invalidate(type: String, localId: String) {
        if (changedAt.size >= 1000) {
            changedAt.clear()
            clearedAt = revision
        }
        changedAt[localId] = ++revision
        charts.keys.removeAll { it.type == type }
    }

    private data class Reply(val session: AzureSession, val response: AzureResponse, val version: Long)

    private suspend fun request(
        path: String, method: String = "GET", limit: Int = 32 * 1024,
        progress: ((Long, Long?) -> Unit)? = null,
    ): Reply {
        val download = path.endsWith("/content")
        if (download) mutableQuota.value?.takeIf { it.resetAt > now() }?.let {
            throw OnlineLibraryException(OnlineLibraryException.Kind.RATE_LIMITED, "Quota exceeded", quota = it)
        }
        var session = sessions.acquire()
        var version = 0L
        suspend fun send(): AzureResponse {
            version = synchronized(this) { revision }
            return http.request(path, method, token = session.token, limit = limit, progress = progress)
        }
        var response = send()
        if (method == "GET" && (response.status == 401 ||
                download && response.status == 426 && response.code == "ENCRYPTION_REQUIRED")) {
            session = sessions.acquire(session)
            response = send()
        }
        if (download && response.status == 429 && response.code == "QUOTA_EXCEEDED") {
            val json = requireNotNull(response.error)
            val quota = DownloadQuota(json.getValue("used").jsonPrimitive.int, json.getValue("limit").jsonPrimitive.int,
                json.getValue("resetAt").jsonPrimitive.long)
            require(quota.used >= quota.limit && quota.limit >= 0 && quota.resetAt > 0)
            synchronized(this) { if (installation == session.installationId) mutableQuota.value = quota }
            throw OnlineLibraryException(OnlineLibraryException.Kind.RATE_LIMITED, "Quota exceeded", quota = quota)
        }
        return Reply(session, response.checked(), version)
    }

    private fun JsonObject.count(name: String): Long = getValue(name).jsonPrimitive.let {
        require(!it.isString && it.long >= 0)
        it.long
    }

    private fun parseEntry(json: JsonObject, updates: MutableMap<String, AzureStats>): OnlineEntry {
        val entry = OnlineLibraryProtocol.apiEntry(json)
        val local = OnlineSource.AZURE.prefix + entry.id
        require(local !in updates)
        updates[local] = AzureStats(json.count("downloadCount"), json.count("playCount"),
            json.count("likeCount"), json.getValue("likedByMe").jsonPrimitive.boolean)
        return entry.copy(id = local)
    }

    @Synchronized private fun publish(version: Long, updates: Map<String, AzureStats>) {
        if (version < clearedAt) return
        val next = LinkedHashMap(mutableStats.value)
        for ((id, update) in updates) {
            if (version >= (changedAt[id] ?: 0L)) next[id] = update
        }
        while (next.size > 1000) next.remove(next.keys.first())
        mutableStats.value = next
    }

    suspend fun page(request: CatalogRequest, force: Boolean): OnlineCatalog = azureOperation {
        val feed = request.feed
        val chart = feed.type != null
        require(feed == HydraFeed.LATEST || chart && request.cursor == null)
        if (chart && !force) synchronized(this) {
            charts[feed]?.takeIf { it.first > now() }?.let { return@azureOperation it.second }
        }
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val path = if (chart) "rankings?type=${feed.type}&period=${feed.window}&limit=50"
            else "scores?limit=50&q=${encode(request.query)}&cursor=${encode(request.cursor.orEmpty())}"
        val (_, response, version) = request(path, limit = 512 * 1024)
        val json = response.json()
        if (chart) require(json.requiredString("type") == feed.type && json.requiredString("period") == feed.window)
        val rows = json.getValue(if (chart) "entries" else "scores").jsonArray
        require(rows.size <= 50)
        val updates = mutableMapOf<String, AzureStats>()
        val positions = mutableMapOf<String, ChartPosition>()
        val entries = rows.map {
            val row = it.jsonObject
            if (!chart) parseEntry(row, updates) else {
                val entry = parseEntry(row.getValue("score").jsonObject, updates)
                val rank = row.getValue("rank").jsonPrimitive.int
                require(rank > 0)
                positions[entry.id] = ChartPosition(rank, 0.0, row.count("count"))
                entry
            }
        }
        val next = if (chart) null else json["nextCursor"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.let {
            require(it.isString)
            it.content.takeIf(String::isNotEmpty)?.also { cursor ->
                require(cursor.length <= 2048 && rows.isNotEmpty() && cursor != request.cursor)
            }
        }
        val page = OnlineCatalog(entries, false, OnlineIndex(1, rows.size, entries.maxOfOrNull { it.updatedAt } ?: 0L,
            emptyMap()), nextCursor = next, chart = positions)
        synchronized(this) {
            publish(version, updates)
            if (version == revision && chart) charts[feed] = now() + 60_000L to page
        }
        page
    }

    suspend fun metadata(localId: String): OnlineEntry = azureOperation {
        val (_, response, version) = request("scores/${OnlineSource.wireId(localId)}")
        val json = response.json()
        val updates = mutableMapOf<String, AzureStats>()
        val entry = parseEntry(json.getValue("score").jsonObject, updates)
        require(entry.id == localId)
        publish(version, updates)
        entry
    }

    suspend fun download(localId: String, progress: ((Long, Long?) -> Unit)?): OnlineScore = azureOperation {
        val entry = metadata(localId)
        val id = OnlineSource.wireId(localId)
        val (session, response) = request("scores/$id/content", limit = AzureCrypto.MAX_PACKET, progress = progress)
        require(response.encryption == AzureCrypto.VERSION)
        val bytes = AzureCrypto.open(session, id, response.bytes)
        try {
            invalidate("download", localId)
            OnlineScore(entry, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes), false)
        } finally { bytes.fill(0) }
    }

    suspend fun setLiked(localId: String, desired: Boolean) = azureOperation {
        val id = OnlineSource.wireId(localId)
        mutations[localId.hashCode().and(31)].withLock {
            if (localId !in stats.value) metadata(localId)
            if (stats.value[localId]?.likedByMe == desired) return@withLock
            try {
                val (session, response) = request("scores/$id/like", if (desired) "POST" else "DELETE")
                val json = response.json()
                require(json.getValue("ok").jsonPrimitive.boolean)
                val liked = json.getValue("liked").jsonPrimitive.boolean
                val count = json.count("likeCount")
                synchronized(this) {
                    if (installation != session.installationId) return@synchronized
                    invalidate("like", localId)
                    val previous = stats.value[localId] ?: return@synchronized
                    mutableStats.value = stats.value + (localId to previous.copy(likedByMe = liked, likeCount = count))
                }
            } catch (e: Exception) {
                // The server may already have applied the change. Never retry the write.
                invalidate("like", localId)
                if (e is CancellationException) {
                    synchronized(this) { mutableStats.value = stats.value - localId }
                    throw e
                }
                try { metadata(localId) } catch (_: OnlineLibraryException) { /* Keep last confirmed state. */ }
                throw e
            }
        }
    }

    suspend fun reportPlay(localId: String) {
        if (OnlineSource.fromId(localId) != OnlineSource.AZURE) return
        try {
            azureOperation {
                val (session, response) = request("scores/${OnlineSource.wireId(localId)}/plays", "POST")
                val json = response.json()
                require(json.getValue("ok").jsonPrimitive.boolean)
                val plays = json.count("playCount")
                synchronized(this) {
                    if (installation != session.installationId) return@synchronized
                    if (json.getValue("counted").jsonPrimitive.boolean) invalidate("play", localId)
                    val previous = stats.value[localId] ?: return@synchronized
                    mutableStats.value = stats.value + (localId to previous.copy(playCount = maxOf(previous.playCount, plays)))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: OnlineLibraryException) {
            // Playback must remain independent of network state. Never replay a play event.
        }
    }
}
