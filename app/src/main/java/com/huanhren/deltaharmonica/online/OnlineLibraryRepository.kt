package com.huanhren.deltaharmonica.online

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class OnlineLibraryRepository internal constructor(
    cacheDirectory: File,
    private val config: OnlineLibraryConfig,
    private val now: () -> Long,
    communityTransport: CommunityTransport?,
) {
    internal constructor(cacheDirectory: File, config: OnlineLibraryConfig, now: () -> Long) :
        this(cacheDirectory, config, now, null)

    constructor(cacheDirectory: File, installationFile: File? = null) :
        this(cacheDirectory, OnlineLibraryConfig(installationFile = installationFile), System::currentTimeMillis)

    private val cache = OnlineLibraryCache(cacheDirectory)
    private val client = OnlineLibraryClient(config, now)
    internal val timings = client.timings
    private val openings = MutableStateFlow(0L)
    internal val appOpenings = openings.asStateFlow()
    // Only a failed catalog needs to retry when the app returns to the foreground.
    internal fun onAppOpened() = openings.update { it + 1 }
    internal val azure by lazy { AzureApi(config, now) }
    private val api = if (config.legacyJsonp) null else DrHydraApi(config, client)
    private val requests = CoroutineScope(Dispatchers.IO + SupervisorJob())
    init { requests.launch { cache.retireOldProviders() } }
    private val catalogFlights = Flights<Long, OnlineCatalog>(requests)
    private val hydraFlights = Flights<Pair<Long, CatalogRequest>, OnlineCatalog>(requests)
    private val transport = communityTransport ?: CommunityTransport { url, limit, force, progress, headers ->
        val detail = url.endsWith(".txt") || url.contains("/deltamusic/get?")
        val hasMirror = url.endsWith(".txt") || url == TdhpLibrary.TREE
        client.readUrl(url, if (detail) "score/community" else "catalog", limit,
            if (detail) config.detailTtlMs else 3_600_000L, force, progress,
            attempts = if (hasMirror) 1 else 2, headers = headers)
    }
    private val community = CommunityLibrary(cache, now, transport)
    private val staticCatalogs = listOf(OnlineSource.TDHP)
        .associateWith { StaticCatalog(it, transport, cache, now) }
    private val staticFlights = Flights<Triple<Long, OnlineSource, String?>, OnlineCatalog>(requests)

    internal suspend fun page(source: OnlineSource, request: CatalogRequest, force: Boolean): OnlineCatalog {
        if (source == OnlineSource.AZURE) return azure.page(request, force)
        if (source == OnlineSource.ORIGINAL) {
            val epoch = cache.generation()
            return directoryFlights.await(epoch to request, force) {
                directory.open(request, force, epoch) { hydraPage(request, force) }
            }
        }
        val reader = staticCatalogs.getValue(source)
        val epoch = cache.generation()
        return staticFlights.await(Triple(epoch, source, request.cursor), force) {
            reader.page(request.cursor, force, epoch)
        }
    }
    private val directory = HydraDirectory(cache)
    private val directoryFlights = Flights<Pair<Long, CatalogRequest>, OnlineCatalog>(requests)
    private val communityFlights = Flights<Pair<Long, OnlineSource>, CommunityLibrary.Result>(requests)
    private val detailFlights = Flights<Pair<Long, String>, OnlineScore>(requests)

    suspend fun catalog(force: Boolean = false): OnlineCatalog {
        val epoch = cache.generation()
        return catalogFlights.await(epoch, force) { fetchCatalog(force, epoch) }
    }

    suspend fun catalog(source: OnlineSource, force: Boolean = false): OnlineCatalog {
        if (source == OnlineSource.AZURE) return page(source, CatalogRequest(), force)
        if (source == OnlineSource.ORIGINAL) return catalog(force)
        if (source in staticCatalogs) return page(source, CatalogRequest(), force)
        val epoch = cache.generation()
        val result = communityFlights.await(epoch to source, force) { community.catalog(source, force, epoch) }
        return result.snapshot.catalog(result.reason)
    }

    internal suspend fun hydraPage(request: CatalogRequest, force: Boolean): OnlineCatalog {
        if (request == CatalogRequest()) return catalog(force)
        return hydraFlights.await(cache.generation() to request, force) {
            requireNotNull(api).catalog(force, request)
        }
    }

    suspend fun detail(
        entry: OnlineEntry,
        force: Boolean = false,
        onProgress: ((Long, Long?) -> Unit)? = null,
    ): OnlineScore = detail(entry.id, force, onProgress)

    suspend fun detail(
        id: String,
        force: Boolean = false,
        onProgress: ((Long, Long?) -> Unit)? = null,
    ): OnlineScore {
        val source = OnlineSource.fromId(id)
        if (source == null) {
            throw OnlineLibraryException(OnlineLibraryException.Kind.INVALID_ID, "曲谱编号无效")
        }
        val epoch = cache.generation()
        // Register before dispatching. The shared worker owns all disk and network I/O.
        if (source == OnlineSource.AZURE) return detailFlights.await(-1L to id, false) { azure.download(id, onProgress) }
        return detailFlights.await(epoch to id, force) {
            if (source == OnlineSource.ORIGINAL) fetchDetail(id, force, onProgress, epoch)
            else community.detail(id, source, force, onProgress, epoch) {
                staticCatalogs[source]?.let { reader ->
                    reader.find(id, epoch)?.let { return@detail it }
                    catalog(source, force)
                    return@detail reader.find(id, epoch)
                        ?: throw OnlineLibraryException(OnlineLibraryException.Kind.NOT_FOUND, "请从曲库中重新选择该曲目")
                }
                val refreshCatalog = force
                communityFlights.await(epoch to source, refreshCatalog) { community.catalog(source, refreshCatalog, epoch) }
            }
        }
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) { directory.clear(); azure.clear() }

    private suspend fun fetchCatalog(force: Boolean, epoch: Long): OnlineCatalog {
        val cached = cache.read(CATALOG_FILE, MAX_CATALOG_BYTES)
        val previous = cached?.let { record ->
            try {
                Json.decodeFromString<CatalogSnapshot>(record.text).also { snapshot ->
                    require(snapshot.index.version == 1 && snapshot.entries.size == snapshot.index.count)
                    require(snapshot.entries.all { OnlineLibraryProtocol.validId(it.id) })
                }
            } catch (_: IllegalArgumentException) {
                cache.write(CATALOG_FILE, null, epoch, MAX_CATALOG_BYTES)
                null
            }
        }
        if (api == null && !force && previous != null && cached.isFresh(now())) return previous.toCatalog()

        try {
            // v1 responses are private, no-store. Old JSONP snapshots remain offline fallbacks.
            if (api != null) return api.catalog(force)
            val response = client.read(
                OnlineLibraryConfig.INDEX_KEY, OnlineLibraryConfig.MAX_INDEX_BYTES, config.catalogTtlMs, force,
            )
            val index = OnlineLibraryProtocol.index(response.text)
            val unchangedEntries = previous?.takeIf { it.index == index }?.entries
            val pages = if (unchangedEntries == null) fetchShards(index, force) else emptyList()
            val entries = unchangedEntries ?: pages.flatMap(Shard::entries)
                .sortedWith(compareByDescending(OnlineEntry::updatedAt).thenBy(String.CASE_INSENSITIVE_ORDER, OnlineEntry::title))
            if (entries.size != index.count || entries.map(OnlineEntry::id).toSet().size != entries.size) {
                throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库目录正在更新，请稍后刷新")
            }
            val snapshot = CatalogSnapshot(index, entries)
            val ttl = cacheTtl(listOf(response.ttlMs) + pages.map(Shard::ttlMs))
            currentCoroutineContext().ensureActive()
            cache.write(
                CATALOG_FILE,
                ttl?.let { OnlineLibraryCache.Record(Json.encodeToString(snapshot), now() + it) },
                epoch,
                MAX_CATALOG_BYTES,
            )
            return snapshot.toCatalog()
        } catch (error: OnlineLibraryException) {
            currentCoroutineContext().ensureActive()
            return previous?.toCatalog(reason = error.message)
                ?.copy(reconnectFailure = error.takeIf { it.reconnectHydra }) ?: throw error
        }
    }

    private suspend fun fetchShards(index: OnlineIndex, force: Boolean): List<Shard> = coroutineScope {
        index.shards.filterValues { it > 0 }.map { (id, count) ->
            async {
                val response = client.read(
                    OnlineLibraryConfig.shardKey(id), OnlineLibraryConfig.MAX_SHARD_BYTES, config.catalogTtlMs, force,
                )
                Shard(OnlineLibraryProtocol.shard(response.text, id, count), response.ttlMs)
            }
        }.awaitAll()
    }

    private suspend fun fetchDetail(
        id: String,
        force: Boolean,
        onProgress: ((Long, Long?) -> Unit)?,
        epoch: Long,
    ): OnlineScore {
        val maxBytes = OnlineLibraryConfig.MAX_DETAIL_BYTES
        val name = "score-$id.cache"
        val cached = cache.read(name, maxBytes)
        val previous = cached?.let {
            try {
                OnlineLibraryProtocol.detail(it.text, id)
            } catch (_: OnlineLibraryException) {
                cache.write(name, null, epoch, maxBytes)
                null
            }
        }
        if (api == null && !force && previous != null && cached.isFresh(now())) return previous

        try {
            if (api != null) return api.detail(id, force, onProgress)
            val response = client.read(OnlineLibraryConfig.scoreKey(id), maxBytes, config.detailTtlMs, force, onProgress)
            val text = response.text
            val score = OnlineLibraryProtocol.detail(text, id)
            currentCoroutineContext().ensureActive()
            val record = response.ttlMs?.let { OnlineLibraryCache.Record(text, now() + it) }
            cache.write(name, record, epoch, maxBytes)
            return score
        } catch (error: OnlineLibraryException) {
            currentCoroutineContext().ensureActive()
            if (error.kind == OnlineLibraryException.Kind.NOT_FOUND) {
                cache.write(name, null, epoch, maxBytes)
                throw error
            }
            return previous?.copy(stale = true, staleReason = error.message) ?: throw error
        }
    }

    private fun cacheTtl(values: List<Long?>): Long? =
        if (values.any { it == null }) null else values.filterNotNull().minOrNull()

    @Serializable
    private data class CatalogSnapshot(val index: OnlineIndex, val entries: List<OnlineEntry>) {
        fun toCatalog(reason: String? = null) = OnlineCatalog(entries, reason != null, index, reason)
    }

    private data class Shard(val entries: List<OnlineEntry>, val ttlMs: Long?)

    // A waiter owns its share of a request. Other screens or events can join
    // that request, and the last departing waiter cancels unfinished work.
    private class Flights<K, V>(private val scope: CoroutineScope) {
        private class Flight<T>(val job: Deferred<T>, var waiters: Int = 0)

        private val ordinary = mutableMapOf<K, Flight<V>>()
        private val refreshes = mutableMapOf<K, Flight<V>>()

        suspend fun await(key: K, force: Boolean, load: suspend () -> V): V {
            currentCoroutineContext().ensureActive()
            val flight = synchronized(this) {
                // A refresh can serve ordinary readers, but a cache hit cannot satisfy a refresh.
                // Serialize the writes so an older response cannot replace the refreshed entry.
                val active = if (force) refreshes else ordinary
                val shared = refreshes[key] ?: active.getOrPut(key) {
                    val prior = if (force) ordinary[key]?.job else null
                    Flight(scope.async(start = CoroutineStart.LAZY) {
                        prior?.join()
                        ensureActive()
                        load()
                    })
                }
                shared.waiters++
                shared
            }
            try {
                return flight.job.await()
            } finally {
                synchronized(this) {
                    flight.waiters--
                    if (flight.waiters == 0) {
                        if (refreshes[key] === flight) {
                            refreshes.remove(key)
                            // An older reader may still be resuming after its worker finished.
                            if (ordinary[key]?.job?.isCompleted == true) ordinary.remove(key)
                        } else if (ordinary[key] === flight) {
                            ordinary.remove(key)
                        }
                        flight.job.cancel()
                    }
                }
            }
        }
    }

    private companion object {
        const val CATALOG_FILE = "catalog.cache"
        const val MAX_CATALOG_BYTES = 16 * 1024 * 1024
    }
}
