package com.huanhren.deltaharmonica.online

import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One reader per source. A continuation retains the unconsumed tail, including split UTF-8 characters. */
internal class StaticCatalog(
    private val source: OnlineSource,
    private val transport: CommunityTransport,
    private val cache: OnlineLibraryCache,
    private val now: () -> Long,
) {
    @Serializable private data class Cursor(
        val token: String = UUID.randomUUID().toString(),
        val mirror: Boolean = false,
        val offset: Int = 0,
        val tail: String = "",
        val more: Boolean = true,
        val validator: String? = null,
        val commit: String? = null,
    )

    @Serializable private data class Page(
        val input: String?,
        val snapshot: CommunityLibrary.Snapshot,
        val next: Cursor?,
    )

    private val mutex = Mutex()
    private val pages = mutableListOf<Page>()
    private var generation = -1L
    private fun name(index: Int) = "page-${source.key}-$index.cache"

    suspend fun page(token: String?, force: Boolean, epoch: Long): OnlineCatalog = mutex.withLock {
        if (generation != epoch) {
            pages.clear()
            generation = epoch
        }
        val index = if (token == null) 0 else {
            val parent = pages.indexOfFirst { it.next?.token == token }
            if (parent < 0) throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "目录已刷新，请重新加载")
            parent + 1
        }
        val record = cache.read(name(index), 512_000)
        val saved = record?.let { decode(it)?.takeIf { page -> page.input == token } }
        var reason: String? = null
        val page = if (!force && saved != null && record.isFresh(now())) saved else try {
            val cursor = pages.getOrNull(index - 1)?.next
            val (fresh, ttl) = try {
                read(index, cursor ?: Cursor(), force)
            } catch (e: OnlineLibraryException) {
                currentCoroutineContext().ensureActive()
                if (cursor != null || e.kind == OnlineLibraryException.Kind.PROTOCOL) throw e
                read(index, Cursor(mirror = true), force)
            }
            cache.write(name(index), ttl?.let {
                OnlineLibraryCache.Record(Json.encodeToString(fresh), now() + it)
            }, epoch, 512_000)
            fresh
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val error = when (e) {
                is OnlineLibraryException -> e
                is IllegalArgumentException, is NoSuchElementException ->
                    OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库目录已变化或数据异常，请刷新", e)
                else -> throw e
            }
            reason = error.message
            saved ?: throw error
        }
        currentCoroutineContext().ensureActive()
        if (pages.getOrNull(index)?.next?.token != page.next?.token || pages.size <= index) {
            pages.subList(index, pages.size).clear()
            pages.add(page)
        } else pages[index] = page
        page.snapshot.catalog(reason).copy(nextCursor = page.next?.token)
    }

    private fun decode(record: OnlineLibraryCache.Record): Page? = try {
        Json.decodeFromString<Page>(record.text).takeIf { page ->
            page.snapshot.entries.size <= 50 && page.snapshot.entries.all { OnlineSource.fromId(it.id) == source }
        }
    } catch (_: IllegalArgumentException) { null }

    // A favorite may refer to a later page after a process restart. Only inspect pages on disk.
    suspend fun find(id: String, epoch: Long): CommunityLibrary.Result? = mutex.withLock {
        if (cache.generation() != epoch) return@withLock null
        var token: String? = null
        for (index in 0 until 500) {
            currentCoroutineContext().ensureActive()
            val memory = if (generation == epoch) pages.getOrNull(index) else null
            if (memory != null && memory.snapshot.entries.none { it.id == id }) {
                token = memory.next?.token ?: break
                continue
            }
            val record = cache.read(name(index), 512_000)
            val page = memory ?: record?.let(::decode) ?: break
            if (page.input != token) break
            if (page.snapshot.entries.any { it.id == id }) {
                val stale = record?.isFresh(now()) == false
                return@withLock CommunityLibrary.Result(page.snapshot, if (stale) "曲库缓存已过期" else null)
            }
            token = page.next?.token ?: break
        }
        null
    }

    private suspend fun read(index: Int, start: Cursor, force: Boolean): Pair<Page, Long?> {
        var ttl: Long? = 3_600_000L
        fun include(value: Long?) { ttl = value?.let { duration -> ttl?.coerceAtMost(duration) } }
        var state = start
        val entries = mutableListOf<OnlineEntry>()
        val tokens = mutableMapOf<String, String>()
        val hashes = mutableMapOf<String, String>()
        var data = Base64.getDecoder().decode(start.tail)
        var pos = 0
        var complete = false
        val mirror = state.mirror
        val block = if (mirror) 12 * 1024 else 20 * 1024
        while (true) {
            currentCoroutineContext().ensureActive()
            while (pos < data.size && data[pos].toInt().toChar() in " \r\n\t,") pos++
            if (pos < data.size && data[pos].toInt().toChar() == ']') {
                if (!mirror) require(!truncated.containsMatchIn(data.decodeToString(pos)))
                complete = true
                break
            }
            if (entries.size == 50) break
            val end = objectEnd(data, pos)
            if (end < 0) {
                val max = 2_000_000
                require(state.more && state.offset < max && data.size - pos < 256_000)
                val url = if (mirror) TdhpLibrary.MIRROR else TdhpLibrary.TREE
                val length = minOf(max - state.offset, block)
                val range = "bytes=${state.offset}-${state.offset + length - 1}"
                val response = transport.get(url, length, force, null, mapOf("Range" to range))
                include(response.ttlMs)
                require(response.bytes.size in 1..length)
                require(state.offset == 0 || state.validator == response.validator)
                data = data.copyOfRange(pos, data.size) + response.bytes
                pos = 0
                if (state.offset == 0) {
                    val opening = data.indexOf('['.code.toByte())
                    require(opening >= 0)
                    val prefix = data.decodeToString(0, opening).trim()
                    run {
                        val key = if (mirror) "files" else "tree"
                        val header = Json.parseToJsonElement("$prefix[]}").jsonObject
                        require(header.getValue(key).jsonArray.isEmpty())
                        if (!mirror) {
                            val sha = header.getValue("sha").jsonPrimitive.content
                            require(sha.matches(Regex("[a-f0-9]{40}")) && !truncated.containsMatchIn(prefix))
                            state = state.copy(commit = sha)
                        }
                    }
                    pos = opening + 1
                }
                state = state.copy(offset = state.offset + response.bytes.size, validator = response.validator,
                    more = response.moreBytes)
                continue
            }
            val row = Json.parseToJsonElement(data.decodeToString(pos, end, throwOnInvalidSequence = true)).jsonObject
            pos = end
            val entry = TdhpLibrary.entry(row, mirror, hashes)
            if (entry != null) entries.add(entry)
        }
        val loaded = index * 50 + entries.size
        require(loaded in 1..5000 && entries.distinctBy { it.id }.size == entries.size)
        val next = if (complete) null else state.copy(
            token = UUID.randomUUID().toString(), tail = Base64.getEncoder().encodeToString(data.copyOfRange(pos, data.size)))
        return Page(if (index == 0) null else start.token,
            CommunityLibrary.Snapshot(entries, tokens, state.commit, hashes), next) to ttl
    }

    // Only decode complete objects. Braces in quoted titles, escapes and split code points are data.
    private fun objectEnd(bytes: ByteArray, start: Int): Int {
        if (start == bytes.size) return -1
        require(bytes[start] == '{'.code.toByte())
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until bytes.size) {
            val c = bytes[i].toInt().toChar()
            when {
                escaped -> escaped = false
                quoted && c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                !quoted && c == '{' -> depth++
                !quoted && c == '}' && --depth == 0 -> return i + 1
            }
        }
        return -1
    }

    private companion object {
        val truncated = Regex("\"truncated\"\\s*:\\s*true")
    }
}
