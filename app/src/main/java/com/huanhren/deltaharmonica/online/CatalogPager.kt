package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class HydraFeed(val label: Int, val window: String?, val type: String? = null, val periodLabel: Int = 0) {
    LATEST(R.string.hydra_latest, null),
    DAY(R.string.hydra_day, "day"),
    WEEK(R.string.hydra_week, "week"),
    DOWNLOAD_DAY(R.string.azure_download, "day", "download", R.string.azure_day),
    DOWNLOAD_WEEK(R.string.azure_download, "week", "download", R.string.azure_week),
    DOWNLOAD_ALL(R.string.azure_download, "all", "download", R.string.azure_all),
    PLAY_DAY(R.string.azure_play, "day", "play", R.string.azure_day),
    PLAY_WEEK(R.string.azure_play, "week", "play", R.string.azure_week),
    PLAY_ALL(R.string.azure_play, "all", "play", R.string.azure_all),
    LIKE_DAY(R.string.azure_like, "day", "like", R.string.azure_day),
    LIKE_WEEK(R.string.azure_like, "week", "like", R.string.azure_week),
    LIKE_ALL(R.string.azure_like, "all", "like", R.string.azure_all),

    ;
    companion object {
        fun options(source: OnlineSource) = entries.filter { it == LATEST || (it.type != null) == (source == OnlineSource.AZURE) }
    }
}

internal data class CatalogRequest(
    val feed: HydraFeed = HydraFeed.LATEST,
    val query: String = "",
    val cursor: String? = null,
)

internal data class CatalogState(
    val request: CatalogRequest = CatalogRequest(),
    val catalog: OnlineCatalog? = null,
    val loading: Boolean = false,
    val error: Exception? = null,
) {
    val appending get() = request.cursor != null && (loading || error != null)
    val reconnectFailure get() = if (loading) null else
        ((error as? OnlineLibraryException) ?: catalog?.reconnectFailure)?.takeIf { it.reconnectHydra }
}

/** Both UI surfaces call this on the main thread. Only a user action can advance a cursor. */
internal class CatalogPager(
    private val scope: CoroutineScope,
    private val load: suspend (CatalogRequest, Boolean) -> OnlineCatalog,
) {
    private val current = MutableStateFlow(CatalogState())
    val state = current.asStateFlow()
    private var job: Job? = null
    private val seen = mutableSetOf<String>()

    fun select(feed: HydraFeed, query: String, force: Boolean = false, debounce: Boolean = false) {
        val request = CatalogRequest(feed, if (feed == HydraFeed.LATEST) query.trim() else "")
        val old = current.value
        val same = old.request.copy(cursor = null) == request
        if (same && (old.loading || !force && (old.catalog != null || old.error != null))) return
        fetch(request, if (same) old.catalog else null, force, debounce)
    }

    fun more(retry: Boolean = false) {
        val old = current.value
        val cursor = old.catalog?.nextCursor ?: return
        if (old.loading || old.request.feed != HydraFeed.LATEST || (old.error != null && !retry)) return
        fetch(old.request.copy(cursor = cursor), old.catalog, false, false)
    }

    fun retryAfterReopen() {
        val old = current.value
        if (old.reconnectFailure == null) return
        if (old.appending) more(retry = true)
        else select(old.request.feed, old.request.query, force = true)
    }

    fun clear() {
        job?.cancel()
        seen.clear()
        current.value = CatalogState()
    }

    private fun fetch(request: CatalogRequest, previous: OnlineCatalog?, force: Boolean, debounce: Boolean) {
        job?.cancel()
        val pending = CatalogState(request, previous, loading = true)
        current.value = pending
        job = scope.launch {
            try {
                if (debounce) delay(300)
                val page = load(request, force)
                currentCoroutineContext().ensureActive()
                val catalog = if (request.cursor == null) {
                    seen.clear()
                    page
                } else {
                    val old = requireNotNull(previous)
                    val merged = (old.entries + page.entries).distinctBy { it.id }
                    if (page.nextCursor in seen || merged.size > OnlineLibraryProtocol.MAX_ENTRIES ||
                        (merged.size == old.entries.size && page.nextCursor != null)
                    ) throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库分页异常，请刷新")
                    old.copy(entries = merged, nextCursor = page.nextCursor,
                        stale = old.stale || page.stale, staleReason = old.staleReason ?: page.staleReason,
                        index = old.index.copy(count = merged.size))
                }
                page.nextCursor?.let(seen::add)
                current.value = CatalogState(request, catalog)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                current.value = pending.copy(loading = false, error = failure)
            }
        }
    }
}
