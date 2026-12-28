package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.message.*

import kotlinx.serialization.Serializable

@Serializable
data class OnlineEntry(
    val id: String,
    val title: String,
    val composer: String,
    val uploader: String,
    val tags: List<String>,
    val difficulty: Int,
    val bpm: Double,
    val durationMs: Long,
    val noteCount: Int,
    val updatedAt: Long,
    val avatar: String = "",
)

@Serializable
data class OnlineIndex(
    val version: Int,
    val count: Int,
    val updatedAt: Long,
    val shards: Map<String, Int>,
)

enum class OnlineSort { NEWEST, TITLE, DIFFICULTY }

@Serializable
data class ChartPosition(val rank: Int, val points: Double, val count: Long? = null)

data class OnlineCatalog(
    val entries: List<OnlineEntry>,
    val stale: Boolean,
    val index: OnlineIndex,
    val staleReason: String? = null,
    val nextCursor: String? = null,
    val chart: Map<String, ChartPosition> = emptyMap(),
    val reconnectFailure: OnlineLibraryException? = null,
) {
    fun search(query: String, tag: String? = null, sort: OnlineSort = OnlineSort.NEWEST): List<OnlineEntry> =
        searchOnlineEntries(entries, query, tag, sort)

    fun page(
        page: Int,
        pageSize: Int = 30,
        query: String = "",
        tag: String? = null,
        sort: OnlineSort = OnlineSort.NEWEST,
    ): List<OnlineEntry> {
        require(page >= 0 && pageSize > 0)
        val matches = search(query, tag, sort)
        val start = page.toLong() * pageSize
        if (start >= matches.size) return emptyList()
        return matches.subList(start.toInt(), (start + pageSize).coerceAtMost(matches.size.toLong()).toInt())
    }
}

internal fun searchOnlineEntries(entries: List<OnlineEntry>, query: String, tag: String?, sort: OnlineSort): List<OnlineEntry> {
    val needle = query.trim()
    val category = tag?.trim().orEmpty()
    val matching = if (needle.isEmpty() && category.isEmpty()) entries else entries.filter { entry ->
        (category.isEmpty() || entry.tags.any { it.equals(category, ignoreCase = true) }) &&
            (needle.isEmpty() || entry.title.contains(needle, ignoreCase = true) ||
                entry.composer.contains(needle, ignoreCase = true) ||
                entry.uploader.contains(needle, ignoreCase = true) ||
                entry.tags.any { it.contains(needle, ignoreCase = true) })
    }
    return when (sort) {
        OnlineSort.NEWEST -> matching
        OnlineSort.TITLE -> matching.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, OnlineEntry::title))
        OnlineSort.DIFFICULTY -> matching.sortedBy(OnlineEntry::difficulty)
    }
}

@Serializable
data class OnlineScore(
    val entry: OnlineEntry,
    val payload: String,
    val stale: Boolean,
    val staleReason: String? = null,
)

class OnlineLibraryException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
    val reconnectHydra: Boolean = false,
    val retryAfter: String? = null,
    val quota: DownloadQuota? = null,
) : Exception(message, cause), HasAppError {
    override val error: AppError get() = if (reconnectHydra) {
        AppError.Context(MessageCode.HYDRA_RECONNECT_HINT, reason)
    } else quota?.let { failure(MessageCode.AZURE_QUOTA, it.used, it.limit, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.resetAt))) } ?: reason

    private val reason: AppError get() = failure(when (kind) {
        Kind.AZURE_UNAVAILABLE -> MessageCode.AZURE_UNAVAILABLE
        Kind.INVALID_ID -> MessageCode.ONLINE_ERROR_INVALID_ID
        Kind.NOT_FOUND -> MessageCode.ONLINE_ERROR_GONE
        Kind.REFUSED -> MessageCode.ONLINE_ERROR_REFUSED
        Kind.UNAUTHORIZED -> MessageCode.ONLINE_ERROR_UNAUTHORIZED
        Kind.INSTALLATION_STORAGE -> MessageCode.ONLINE_ERROR_INSTALLATION_STORAGE
        Kind.RATE_LIMITED -> MessageCode.ONLINE_ERROR_RATE_LIMIT
        Kind.SERVER -> MessageCode.ONLINE_ERROR_SERVER
        Kind.NETWORK -> MessageCode.ONLINE_ERROR_NETWORK
        Kind.TIMEOUT -> MessageCode.ONLINE_ERROR_TIMEOUT
        Kind.PROTOCOL -> MessageCode.ONLINE_ERROR_PROTOCOL
    })
    enum class Kind { AZURE_UNAVAILABLE, INVALID_ID, NOT_FOUND, REFUSED, UNAUTHORIZED, INSTALLATION_STORAGE, RATE_LIMITED, SERVER, NETWORK, TIMEOUT, PROTOCOL }
}
