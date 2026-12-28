package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.midi.ScoreConversionCache.sha256
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun interface CommunityTransport {
    suspend fun get(
        url: String,
        limit: Int,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)?,
        headers: Map<String, String>,
    ): OnlineLibraryClient.Response
}

internal suspend fun CommunityTransport.get(
    url: String,
    limit: Int,
    force: Boolean,
    progress: ((Long, Long?) -> Unit)?,
): OnlineLibraryClient.Response = get(url, limit, force, progress, emptyMap())

internal class CommunityLibrary(
    private val cache: OnlineLibraryCache,
    private val now: () -> Long,
    private val transport: CommunityTransport,
) {
    @Serializable
    data class Snapshot(
        val entries: List<OnlineEntry>,
        val tokens: Map<String, String> = emptyMap(),
        val commit: String? = null,
        val hashes: Map<String, String> = emptyMap(),
    ) {
        fun entry(id: String) = entries.firstOrNull { it.id == id }
            ?: throw OnlineLibraryException(OnlineLibraryException.Kind.NOT_FOUND, "该曲目已不在当前曲库")

        fun catalog(reason: String?) = OnlineCatalog(entries, reason != null, OnlineIndex(1, entries.size, 0, emptyMap()), reason)
    }

    data class Result(val snapshot: Snapshot, val reason: String? = null)
    private data class Loaded<T>(val value: T, val ttl: Long?)

    suspend fun catalog(source: OnlineSource, force: Boolean, epoch: Long): Result {
        val name = "catalog-${source.key}.cache"
        val record = cache.read(name, MAX_CATALOG)
        val saved = record?.let {
            try {
                Json.decodeFromString<Snapshot>(it.text).takeIf { data ->
                    data.entries.isNotEmpty() && data.entries.all { row -> OnlineSource.fromId(row.id) == source }
                }
            } catch (_: IllegalArgumentException) { null }
        }
        if (!force && saved != null && record.isFresh(now())) return Result(saved)
        try {
            val fresh = when (source) {
                OnlineSource.PRECISION -> precisionCatalog(force)
                else -> error("Static catalogs use range requests")
            }
            currentCoroutineContext().ensureActive()
            cache.write(name, fresh.ttl?.let {
                OnlineLibraryCache.Record(Json.encodeToString(fresh.value), now() + it)
            }, epoch, MAX_CATALOG)
            return Result(fresh.value)
        } catch (error: OnlineLibraryException) {
            currentCoroutineContext().ensureActive()
            return Result(saved ?: throw error, error.message)
        }
    }

    suspend fun detail(
        id: String,
        source: OnlineSource,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)?,
        epoch: Long,
        load: suspend () -> Result,
    ): OnlineScore {
        val name = "score-$id.cache"
        val record = cache.read(name, MAX_DETAIL)
        val saved = record?.let {
            try {
                Json.decodeFromString<OnlineScore>(it.text).takeIf { score -> score.entry.id == id }
            } catch (_: IllegalArgumentException) { null }
        }
        if (!force && saved != null && record.isFresh(now())) return saved
        try {
            val fresh = when (source) {
                OnlineSource.TDHP -> {
                    val (snapshot, reason) = load()
                    val entry = snapshot.entry(id)
                    val response = withFallback { raw ->
                        val url = validated { TdhpLibrary.scoreUrl(snapshot.commit, entry.title, cdn = !raw) }
                        val file = transport.get(url, 256_000, force, progress)
                        if (snapshot.commit == null) validated {
                            TdhpLibrary.verify(file.bytes, snapshot.hashes.getValue(id))
                        }
                        file
                    }
                    val score = validated { TdhpLibrary.score(entry, response.text) }
                    if (reason != null) return score.copy(stale = true, staleReason = reason)
                    Loaded(score, response.ttlMs)
                }
                OnlineSource.PRECISION -> {
                    val (snapshot, reason) = load()
                    val entry = snapshot.entry(id)
                    val remoteName = validated { requireNotNull(snapshot.tokens[id]) }
                    val score = precisionDetail(entry, remoteName, force, progress)
                    if (reason != null) return score.value.copy(stale = true, staleReason = reason)
                    score
                }
                else -> error("Unexpected community source")
            }
            currentCoroutineContext().ensureActive()
            cache.write(name, fresh.ttl?.let {
                OnlineLibraryCache.Record(Json.encodeToString(fresh.value), now() + it)
            }, epoch, MAX_DETAIL)
            return fresh.value
        } catch (error: OnlineLibraryException) {
            currentCoroutineContext().ensureActive()
            if (error.kind == OnlineLibraryException.Kind.NOT_FOUND) {
                cache.write(name, null, epoch, MAX_DETAIL)
                throw error
            }
            return saved?.copy(stale = true, staleReason = error.message) ?: throw error
        }
    }

    private suspend fun <T> withFallback(fetch: suspend (Boolean) -> T): T = try {
        fetch(false)
    } catch (failure: OnlineLibraryException) {
        currentCoroutineContext().ensureActive()
        if (failure.kind == OnlineLibraryException.Kind.PROTOCOL) throw failure
        fetch(true)
    }

    private suspend fun precisionCatalog(force: Boolean): Loaded<Snapshot> = validated {
        val response = transport.get(PRECISION_CATALOG, 2_000_000, force, null)
        val entries = mutableListOf<OnlineEntry>()
        val tokens = HashMap<String, String>()
        for (match in PRECISION_ROW.findAll(response.text)) {
            val href = decodeHtml(match.groupValues[1])
            val uri = runCatching { URI(href) }.getOrNull()
            requireNotNull(uri)
            require(uri.scheme == null && uri.host == null && uri.query == null && uri.fragment == null)
            require(uri.rawPath.startsWith("/song/"))
            val remoteName = uri.path.substringAfterLast('/')
            require(remoteName.length in 5..320 && remoteName.endsWith(".mid", ignoreCase = true))
            require(remoteName.none { it == '/' || it == '\\' || it.isISOControl() })

            val body = match.groupValues[2]
            val title = PRECISION_TITLE.find(body)?.let { htmlText(it.groupValues[1]) }.orEmpty()
            val uploader = PRECISION_UPLOADER.find(body)?.let { htmlText(it.groupValues[1]) }.orEmpty()
            val seconds = requireNotNull(PRECISION_DURATION.find(body)?.groupValues?.get(1)?.toLongOrNull())
            val difficulty = PRECISION_DIFFICULTY.find(body)?.let { htmlText(it.groupValues[1]) }.orEmpty()
            require(title.isNotEmpty() && seconds in 0..86_400)

            val id = OnlineSource.PRECISION.prefix + sha256(remoteName.toByteArray()).take(24)
            require(OnlineSource.fromId(id) == OnlineSource.PRECISION && tokens.put(id, remoteName) == null)
            val difficultyValue = when (difficulty) {
                "入门" -> 1
                "普通" -> 2
                "较难" -> 3
                "困难" -> 4
                else -> 0
            }
            val tags = listOf("三角洲行动", difficulty).filter(String::isNotBlank)
            entries += OnlineEntry(
                id, title.take(160), "", uploader.take(160), tags, difficultyValue, 0.0,
                seconds * 1000, 0, 0,
            )
        }
        require(entries.size in 1..5000)
        Loaded(Snapshot(entries, tokens), response.ttlMs)
    }

    private suspend fun precisionDetail(
        entry: OnlineEntry,
        remoteName: String,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)?,
    ): Loaded<OnlineScore> = validated {
        val pageUrl = URI("https", "precisionmidi.cloud", "/song/$remoteName", null).toASCIIString()
        val page = transport.get(pageUrl, 512_000, force, null)
        val token = PRECISION_TOKEN.find(page.text)?.groupValues?.get(1)
        requireNotNull(token)
        val encodedName = URLEncoder.encode(remoteName, "UTF-8")
        val file = transport.get(
            "$PRECISION_BASE/deltamusic/get?name=$encodedName&v=1.0.5",
            2_000_000,
            force,
            progress,
            mapOf("X-DM-Token" to token),
        )
        Loaded(CommunityScore.midi(entry, file.bytes), ttl(listOf(page.ttlMs, file.ttlMs)))
    }

    private fun htmlText(value: String) = decodeHtml(HTML_TAGS.replace(value, "")).trim()

    private fun decodeHtml(value: String) = HTML_ENTITY.replace(value) { match ->
        when (match.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "#39" -> "'"
            else -> match.value
        }
    }

    private fun ttl(values: List<Long?>) = if (null in values) null else values.filterNotNull().minOrNull()

    private inline fun <T> validated(read: () -> T): T = try {
        read()
    } catch (error: IllegalArgumentException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库数据格式或校验值异常", error)
    } catch (error: NoSuchElementException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库返回的字段不完整", error)
    }

    private companion object {
        const val PRECISION_BASE = "https://precisionmidi.cloud"
        const val PRECISION_CATALOG = "$PRECISION_BASE/game/deltaforce"
        const val MAX_CATALOG = 16 * 1024 * 1024
        const val MAX_DETAIL = 320 * 1024
        val PRECISION_ROW = Regex(
            "<a\\s+class=\"row\"\\s+href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            RegexOption.DOT_MATCHES_ALL,
        )
        val PRECISION_TITLE = Regex("<span class=\"t\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
        val PRECISION_UPLOADER = Regex("<span class=\"u\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
        val PRECISION_DURATION = Regex("<span>([0-9]{1,5}) 秒</span>")
        val PRECISION_DIFFICULTY = Regex("<span class=\"badge[^\"]*\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
        val PRECISION_TOKEN = Regex("\\bvar\\s+PUB\\s*=\\s*\"([A-Za-z0-9_-]{16,128})\"")
        val HTML_TAGS = Regex("<[^>]*>")
        val HTML_ENTITY = Regex("&(amp|lt|gt|quot|#39);")
    }
}
