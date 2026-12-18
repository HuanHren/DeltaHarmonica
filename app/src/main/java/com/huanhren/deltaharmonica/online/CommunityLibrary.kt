package com.huanhren.deltaharmonica.online

import com.huanhren.deltaharmonica.midi.ScoreConversionCache.sha256
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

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
                OnlineSource.SKY -> skyCatalog(force)
                OnlineSource.PRECISION -> precisionCatalog(force)
                OnlineSource.TDHP -> withFallback { mirror ->
                    val url = if (mirror) TdhpLibrary.MIRROR else TdhpLibrary.TREE
                    val response = transport.get(url, 2_000_000, force, null)
                    validated { Loaded(TdhpLibrary.catalog(response.text, mirror), response.ttlMs) }
                }
                else -> midiCatalog(source, force)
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
        selected: OnlineEntry?,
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
            // Git-backed sources resolve the score against a specific catalog snapshot.
            if (source == OnlineSource.SKY) {
                val (snapshot, reason) = load()
                val entry = snapshot.entry(id)
                return validated {
                    CommunityScore.score(entry, CommunityScore.skyNotes(requireNotNull(snapshot.tokens[id])))
                        .copy(stale = reason != null, staleReason = reason)
                }
            }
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
                else -> {
                    val entry = selected ?: load().snapshot.entry(id)
                    validated { midiDetail(source, entry, force, progress) }
                }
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

    private suspend fun skyCatalog(force: Boolean): Loaded<Snapshot> {
        var failure: OnlineLibraryException? = null
        for (url in SKY_URLS) {
            try {
                val response = transport.get(url, 2_000_000, force, null)
                return validated {
                    val json = Json.parseToJsonElement(response.text).jsonObject
                    require(json.number("version") == 2)
                    val tokens = HashMap<String, String>()
                    val songs = json.getValue("songs").jsonArray
                    require(songs.size in 1..5000)
                    val entries = songs.map { song ->
                        val row = song.jsonObject
                        val title = row.string("name").trim()
                        require(title.length in 1..160)
                        val id = OnlineSource.SKY.prefix + sha256(title.toByteArray()).take(24)
                        val text = row.string("tokens")
                        require(tokens.put(id, text) == null)
                        val notes = CommunityScore.skyNotes(text)
                        OnlineEntry(id, title, "", "yhf1111232", listOf("Sky"), 0, 0.0,
                            notes.maxOf { it.startMs + it.durationMs }, notes.size, 0)
                    }
                    Loaded(Snapshot(entries, tokens), response.ttlMs)
                }
            } catch (error: OnlineLibraryException) {
                currentCoroutineContext().ensureActive()
                failure = error
            }
        }
        throw checkNotNull(failure)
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

    private suspend fun midiCatalog(source: OnlineSource, force: Boolean): Loaded<Snapshot> = validated {
        val category = requireNotNull(source.category)
        val summary = transport.get("$LIB/data/summary.json", 128_000, force, null)
        val group = Json.parseToJsonElement(summary.text).jsonObject.getValue("categories").jsonArray
            .map { it.jsonObject }.singleOrNull { it.string("id") == category }
        requireNotNull(group)
        val count = group.number("count")
        val chunks = group.number("chunks")
        require(count in 1..25_000 && chunks in 1..50)
        val pages = coroutineScope {
            (0 until chunks).map { page ->
                async {
                    val response = transport.get("$LIB/data/cat-$category-$page.json", 1_000_000, force, null)
                    val rows = Json.parseToJsonElement(response.text).jsonArray
                    require(rows.size in 1..1000)
                    Loaded(rows.map { midiEntry(source, it.jsonObject) }, response.ttlMs)
                }
            }.awaitAll()
        }
        val entries = pages.flatMap { it.value }
        require(entries.size == count && entries.distinctBy { it.id }.size == count)
        Loaded(Snapshot(entries), ttl(listOf(summary.ttlMs) + pages.map { it.ttl }))
    }

    private fun midiEntry(source: OnlineSource, row: JsonObject): OnlineEntry {
        val remoteId = row.string("id")
        val id = source.prefix + remoteId
        require(OnlineSource.fromId(id) == source && row.string("f") == "main/${source.category}/$remoteId.mid")
        val composer = listOf("cnzh", "cn").mapNotNull { row[it]?.jsonPrimitive?.contentOrNull }
            .distinct().joinToString(" · ").take(160)
        val tags = listOf("r", "form", "l").mapNotNull { row[it]?.jsonPrimitive?.contentOrNull?.take(32) }
            .filter(String::isNotBlank).distinct()
        val seconds = row.getValue("du").jsonPrimitive.long
        val notes = row.number("nn")
        require(seconds in 0..86_400 && notes in 0..1_000_000)
        val title = row.string("t").replace("%20", " ").trim().take(160)
        require(title.isNotEmpty())
        return OnlineEntry(id, title, composer, "MIDI CN", tags, 0, 0.0, seconds * 1000, notes, 0)
    }

    private suspend fun midiDetail(
        source: OnlineSource,
        entry: OnlineEntry,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)?,
    ): Loaded<OnlineScore> {
        val path = "main/${source.category}/${entry.id.removePrefix(source.prefix)}.mid"
        val bucket = sha256(path.toByteArray()).take(2)
        val locator = transport.get("$LIB/data/midi-locator.json", 128_000, force, null)
        val json = Json.parseToJsonElement(locator.text).jsonObject
        require(json.number("schema") == 1 && json.string("algorithm") == "sha256-utf8-prefix2")
        val target = json.getValue("buckets").jsonObject.getValue(bucket).jsonObject
        val origin = target.string("origin")
        val index = target.string("index")
        require(origin in ORIGINS && index.substringBefore("/data/") in ORIGINS)
        require(INDEX_PATH.matches(index.substringAfter("/data/")) && index.endsWith("/$bucket.json"))
        val lookup = transport.get(index, 512_000, force, null)
        val item = Json.parseToJsonElement(lookup.text).jsonObject.getValue(path).jsonArray
        require(item.size >= 2)
        val hash = item[0].jsonPrimitive.content
        val length = item[1].jsonPrimitive.int
        require(HASH.matches(hash) && length in 1..2_000_000)
        val file = transport.get("$origin/midi/${hash.take(2)}/$hash.mid", length, force, progress)
        require(file.bytes.size == length && sha256(file.bytes) == hash)
        return Loaded(CommunityScore.midi(entry, file.bytes), ttl(listOf(locator.ttlMs, lookup.ttlMs, file.ttlMs)))
    }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.also { require(it.isString) }.content
    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.int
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
        const val LIB = "https://lib.midicn.com"
        val ORIGINS = setOf(LIB, "https://midi.midicn.com", "https://zip.midicn.com")
        val INDEX_PATH = Regex("midi/[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,63}/[0-9a-f]{2}[.]json")
        val HASH = Regex("[a-f0-9]{64}")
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
        val SKY_URLS = listOf(
            "https://cdn.jsdelivr.net/gh/yhf1111232/sky-piano-songs@main/songlib.json",
            "https://raw.githubusercontent.com/yhf1111232/sky-piano-songs/main/songlib.json",
        )
    }
}
