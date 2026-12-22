package com.huanhren.deltaharmonica.online

import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** User-visible directory only. Never persist HTTP responses, search text, session data or score bodies. */
internal class HydraDirectory(private val cache: OnlineLibraryCache) {
    @Serializable
    private data class Page(
        val entries: List<OnlineEntry>,
        val next: String?,
        val chart: Map<String, ChartPosition>,
    )

    private val lock = Mutex()
    private var revision = 0L
    private val searches = LinkedHashMap<CatalogRequest, OnlineCatalog>(8, 0.75f, true)

    suspend fun clear() = lock.withLock {
        revision++
        searches.clear()
        cache.clear()
    }

    suspend fun open(
        request: CatalogRequest,
        force: Boolean,
        epoch: Long,
        load: suspend () -> OnlineCatalog,
    ): OnlineCatalog {
        val search = request.query.isNotEmpty()
        val version = lock.withLock {
            if (!force && epoch == cache.generation()) {
                val saved = if (search) searches[request] else read(request)
                if (saved != null) return saved
            }
            revision
        }
        val page = load()
        if (page.stale) return page
        lock.withLock {
            if (epoch != cache.generation() || version != revision) return page
            if (search) {
                if (force) searches.keys.removeAll { it.query == request.query }
                searches[request] = page
                if (searches.size > 8) searches.remove(searches.keys.first())
            } else {
                // A refreshed first page may have a different ordering even with the same cursor.
                if (request == CatalogRequest()) {
                    revision++
                    cache.clearHydraPages(epoch)
                    searches.clear()
                }
                val saved = Page(page.entries.map { it.copy(avatar = "") }, page.nextCursor, page.chart)
                cache.write(name(request), OnlineLibraryCache.Record(Json.encodeToString(saved), Long.MAX_VALUE),
                    epoch, MAX_PAGE_BYTES)
            }
        }
        return page
    }

    private fun read(request: CatalogRequest): OnlineCatalog? {
        val record = cache.read(name(request), MAX_PAGE_BYTES) ?: return null
        val page = try {
            Json.decodeFromString<Page>(record.text)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val rows = page.entries
        if (rows.size > 50 || rows.any { !OnlineLibraryProtocol.validId(it.id) } ||
            rows.distinctBy { it.id }.size != rows.size) return null
        if (request.feed == HydraFeed.LATEST) {
            if (page.chart.isNotEmpty() || page.next != null &&
                (page.next.length !in 1..2048 || page.next == request.cursor || rows.isEmpty())) return null
        } else if (page.next != null || page.chart.keys != rows.map { it.id }.toSet()) return null
        return OnlineCatalog(rows, false, OnlineIndex(1, rows.size, rows.maxOfOrNull { it.updatedAt } ?: 0, emptyMap()),
            nextCursor = page.next, chart = page.chart)
    }

    private fun name(request: CatalogRequest): String {
        val cursor = request.cursor
        if (cursor == null) return "page-${OnlineSource.ORIGINAL.key}-${request.feed.ordinal}.cache"
        val key = MessageDigest.getInstance("SHA-256").digest(cursor.toByteArray()).toHexString()
        return "hydra-$key.cache"
    }

    private companion object {
        const val MAX_PAGE_BYTES = 1024 * 1024
    }
}
